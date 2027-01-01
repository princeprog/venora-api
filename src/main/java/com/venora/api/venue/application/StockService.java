package com.venora.api.venue.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/**
 * Counted stock of consumable extras. A booking takes units when it is made and gives them back if it is canceled or
 * expires; staff restock and count. The on-hand number changes in one conditional update, so two bookings can never
 * sell more units than remain, and every change has a movement row.
 */
@Service
public class StockService {

	private final JdbcClient jdbc;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final Clock clock;

	StockService(JdbcClient jdbc, BusinessAccess access, ActivityRecorder activity, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.activity = activity;
		this.clock = clock;
	}

	/** Takes units for a booking. Nothing happens for stock that is not counted; 409 {@code out_of_stock} if short. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void take(UUID businessId, UUID serviceId, int quantity, UUID reservationId, UUID itemId) {
		int updated = jdbc.sql("""
				update venue.additional_services set stock_on_hand = stock_on_hand - :quantity, updated_at = now()
				where id = :id and business_id = :business and stock_on_hand is not null and stock_on_hand >= :quantity
				""")
			.param("quantity", quantity)
			.param("id", serviceId)
			.param("business", businessId)
			.update();
		if (updated == 0) {
			Row row = row(businessId, serviceId);
			if (row.onHand() == null) {
				return;
			}
			throw outOfStock(row.name(), row.onHand());
		}
		move(businessId, serviceId, reservationId, itemId, -quantity, "sale", null);
	}

	/** Gives back what a booking took and has not returned yet. Safe to call more than once. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void giveBack(UUID businessId, UUID reservationId) {
		List<Net> taken = jdbc.sql("""
				select service_id, sum(quantity_delta) from venue.stock_movements
				where business_id = :business and reservation_id = :reservation
				group by service_id having sum(quantity_delta) < 0
				""")
			.param("business", businessId)
			.param("reservation", reservationId)
			.query((rs, n) -> new Net(rs.getObject(1, UUID.class), rs.getInt(2)))
			.list();
		for (Net net : taken) {
			int updated = jdbc.sql("""
					update venue.additional_services set stock_on_hand = stock_on_hand + :quantity, updated_at = now()
					where id = :id and stock_on_hand is not null
					""").param("quantity", -net.delta()).param("id", net.serviceId()).update();
			if (updated > 0) {
				move(businessId, net.serviceId(), reservationId, null, -net.delta(), "return", null);
			}
		}
	}

	@Transactional(readOnly = true)
	public StockView stock(UUID businessId, UUID serviceId) {
		Row row = row(businessId, serviceId);
		access.requireRead(businessId, Permissions.VENUE_MANAGE, row.branchId());
		return view(row, businessId, serviceId);
	}

	/**
	 * Staff record a delivery ({@code restock}, units added) or a count ({@code count}, units found on the shelf).
	 * The first change starts counting a consumable.
	 */
	@Transactional
	public StockView change(UUID businessId, UUID serviceId, StockChange in) {
		Row row = lock(businessId, serviceId);
		access.require(businessId, Permissions.VENUE_MANAGE, row.branchId());
		if (!"consumable".equals(row.kind())) {
			throw ApiException.invalidField("reason", "Only consumable extras have stock to count.");
		}
		int current = row.onHand() == null ? 0 : row.onHand();
		int next;
		switch (in.reason() == null ? "" : in.reason()) {
			case "restock" -> {
				if (in.quantity() < 1) {
					throw ApiException.invalidField("quantity", "Enter how many units arrived.");
				}
				next = current + in.quantity();
			}
			case "count" -> {
				if (in.quantity() < 0) {
					throw ApiException.invalidField("quantity", "Enter the number of units on hand.");
				}
				next = in.quantity();
			}
			default -> throw ApiException.invalidField("reason", "Choose restock or count.");
		}
		jdbc.sql("update venue.additional_services set stock_on_hand = :next, updated_at = now() where id = :id")
			.param("next", next)
			.param("id", serviceId)
			.update();
		String note = in.note() == null || in.note().isBlank() ? null : in.note().strip();
		if (next != current) {
			move(businessId, serviceId, null, null, next - current, in.reason(), note);
		}
		activity.record(businessId, "stock." + in.reason(), "additional_service", serviceId,
				row.onHand() == null ? null : Map.of("onHand", row.onHand()), Map.of("onHand", next), note);
		return view(row(businessId, serviceId), businessId, serviceId);
	}

	private StockView view(Row row, UUID businessId, UUID serviceId) {
		List<Movement> movements = jdbc.sql("""
				select occurred_at, quantity_delta, reason, note, reservation_id from venue.stock_movements
				where business_id = :business and service_id = :service
				order by occurred_at desc, id desc limit 50
				""")
			.param("business", businessId)
			.param("service", serviceId)
			.query((rs, n) -> new Movement(rs.getTimestamp(1).toInstant(), rs.getInt(2), rs.getString(3),
					rs.getString(4), rs.getObject(5, UUID.class)))
			.list();
		return new StockView(serviceId, row.name(), row.onHand(), movements);
	}

	private void move(UUID businessId, UUID serviceId, UUID reservationId, UUID itemId, int delta, String reason,
			String note) {
		jdbc.sql("""
				insert into venue.stock_movements (business_id, service_id, reservation_id, item_id, actor_id,
				                                   quantity_delta, reason, note, occurred_at)
				values (:business, :service, :reservation, :item, :actor, :delta, :reason, :note, :at)
				""")
			.param("business", businessId)
			.param("service", serviceId)
			.param("reservation", reservationId)
			.param("item", itemId)
			.param("actor", CurrentUser.findId().orElse(null))
			.param("delta", delta)
			.param("reason", reason)
			.param("note", note)
			.param("at", Timestamp.from(clock.instant()))
			.update();
	}

	private Row row(UUID businessId, UUID serviceId) {
		return select(businessId, serviceId, "");
	}

	private Row lock(UUID businessId, UUID serviceId) {
		return select(businessId, serviceId, " for update");
	}

	private Row select(UUID businessId, UUID serviceId, String suffix) {
		return jdbc.sql("""
				select branch_id, name, kind, stock_on_hand from venue.additional_services
				where id = :id and business_id = :business""" + suffix)
			.param("id", serviceId)
			.param("business", businessId)
			.query((rs, n) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
					(Integer) rs.getObject(4)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("Extra"));
	}

	static ApiException outOfStock(String name, int onHand) {
		return new ApiException(HttpStatus.CONFLICT, "out_of_stock",
				onHand == 0 ? name + " is sold out." : "Only " + onHand + " of " + name + " left.",
				Map.of("name", name, "onHand", onHand));
	}

	private record Row(UUID branchId, String name, String kind, Integer onHand) {
	}

	private record Net(UUID serviceId, int delta) {
	}

	/** {@code reason} is restock (units added) or count (units found). */
	public record StockChange(String reason, int quantity, String note) {
	}

	/** {@code onHand} is null until the venue starts counting. Latest 50 movements first. */
	public record StockView(UUID serviceId, String name, Integer onHand, List<Movement> movements) {
	}

	public record Movement(Instant at, int quantity, String reason, String note, UUID reservationId) {
	}

}
