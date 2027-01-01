package com.venora.api.booking.domain;

import java.math.BigDecimal;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A charge on a booking, copied from its quote so later price changes never touch it. */
@Entity
@Table(schema = "booking", name = "reservation_items")
public class ReservationItem extends BaseEntity {

	public enum Kind {

		RENTAL, EXTRA, DISCOUNT, FEE;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID reservationId;

	private UUID quoteLineId;

	private UUID serviceId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Kind kind;

	@Column(nullable = false)
	private String description;

	@Column(nullable = false)
	private BigDecimal quantity;

	@Column(nullable = false)
	private long unitPrice;

	@Column(nullable = false)
	private long amount;

	protected ReservationItem() {
	}

	public ReservationItem(UUID businessId, UUID reservationId, UUID quoteLineId, UUID serviceId, Kind kind,
			String description, BigDecimal quantity, long unitPrice, long amount) {
		this.businessId = businessId;
		this.reservationId = reservationId;
		this.quoteLineId = quoteLineId;
		this.serviceId = serviceId;
		this.kind = kind;
		this.description = description;
		this.quantity = quantity;
		this.unitPrice = unitPrice;
		this.amount = amount;
	}

	public static ReservationItem from(QuoteLine line, UUID reservationId) {
		Kind kind = switch (line.getKind()) {
			case RENTAL -> Kind.RENTAL;
			case EXTRA -> Kind.EXTRA;
			case DISCOUNT -> Kind.DISCOUNT;
		};
		return new ReservationItem(line.getBusinessIdForCopy(), reservationId, line.getId(), line.getServiceId(), kind,
				line.getLabel(), line.getQuantity(), line.getUnitPrice(), line.getAmount());
	}

	public UUID getReservationId() {
		return reservationId;
	}

	public UUID getServiceId() {
		return serviceId;
	}

	public Kind getKind() {
		return kind;
	}

	public String getDescription() {
		return description;
	}

	public BigDecimal getQuantity() {
		return quantity;
	}

	public long getUnitPrice() {
		return unitPrice;
	}

	public long getAmount() {
		return amount;
	}

}
