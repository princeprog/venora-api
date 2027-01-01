package com.venora.api.booking.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import com.venora.api.booking.application.ReservationBalances.Balance;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationItem;
import com.venora.api.booking.domain.ReservationItemRepository;
import com.venora.api.customer.application.CustomerService.CustomerView;

/** Builds booking views. Staff views carry contacts and notes; guest views carry neither about anyone else. */
@Component
public class BookingViews {

	private final ReservationItemRepository items;

	private final ObjectProvider<ReservationBalances> balances;

	BookingViews(ReservationItemRepository items, ObjectProvider<ReservationBalances> balances) {
		this.items = items;
		this.balances = balances;
	}

	Balance balance(Reservation r) {
		ReservationBalances provider = balances.getIfAvailable();
		return provider == null ? Balance.unpaid(r.getTotal()) : provider.of(r.getId(), r.getTotal());
	}

	List<ItemView> items(Reservation r) {
		return items.findByReservationIdOrderByCreatedAt(r.getId())
			.stream()
			.map(i -> new ItemView(i.getKind().name().toLowerCase(), i.getDescription(), i.getQuantity(),
					i.getUnitPrice(), i.getAmount()))
			.toList();
	}

	/** Balances of many bookings in a few queries, for lists. */
	Map<UUID, Balance> balances(Collection<Reservation> list) {
		ReservationBalances provider = balances.getIfAvailable();
		Map<UUID, Long> totals = list.stream().collect(Collectors.toMap(Reservation::getId, Reservation::getTotal));
		if (provider == null) {
			Map<UUID, Balance> unpaid = new HashMap<>();
			totals.forEach((id, total) -> unpaid.put(id, Balance.unpaid(total)));
			return unpaid;
		}
		return provider.of(totals);
	}

	ReservationView staff(Reservation r, String spaceName, String branchName, ZoneId zone, CustomerView customer,
			boolean withItems) {
		return staff(r, spaceName, branchName, zone, customer, withItems, balance(r));
	}

	ReservationView staff(Reservation r, String spaceName, String branchName, ZoneId zone, CustomerView customer,
			boolean withItems, Balance b) {
		var start = r.getStartsAt().atZone(zone);
		var end = r.getEndsAt().atZone(zone);
		return new ReservationView(r.getId(), r.getReference(), r.getState().value(), r.getSource().value(),
				r.getBranchId(), branchName, r.getSpaceId(), spaceName, start.toLocalDate(), start.toLocalTime(),
				QuoteService.endTime(start, end), r.getStartsAt(), r.getEndsAt(),
				new CustomerSummary(customer.id(), customer.name(), customer.email(), customer.phone(),
						customer.verifiedAt() != null),
				r.getTotal(), r.getDeposit(), b.paid(), b.balance(), r.getHoldUntil(), r.getReviewDue(),
				r.getStaffNote(), withItems ? items(r) : List.of(), r.getCreatedAt(), r.getSeriesId());
	}

	public record ItemView(String kind, String description, java.math.BigDecimal quantity, long unitPrice,
			long amount) {
	}

	public record CustomerSummary(UUID id, String name, String email, String phone, boolean verified) {
	}

	/** Staff view. Amounts in centavos; {@code paid} counts verified money only. */
	public record ReservationView(UUID id, String reference, String state, String source, UUID branchId,
			String branchName, UUID spaceId, String spaceName, LocalDate date, LocalTime start, LocalTime end,
			Instant startsAt, Instant endsAt, CustomerSummary customer, long total, long deposit, long paid,
			long balance, Instant holdUntil, Instant reviewDue, String staffNote, List<ItemView> items,
			Instant createdAt, UUID seriesId) {
	}

	/**
	 * What the guest sees through the private link: their own booking, the venue and how to pay. {@code laterInSeries}
	 * counts the later dates of a repeat booking that canceling "this and later dates" would also cancel.
	 * {@code checkInCode} is the text of the QR code shown at the desk, once the booking is confirmed.
	 */
	public record GuestBookingView(String reference, String state, String businessName, String slug,
			String branchName, String branchAddress, String timeZone, String spaceName, LocalDate date,
			LocalTime start, LocalTime end, Instant startsAt, Instant endsAt, String guestName, List<ItemView> items,
			long total, long deposit, long paid, long amountDueNow, long balance, Instant holdUntil,
			Instant reviewDue, Map<String, Object> paymentInstructions, int cancelMin, Map<String, Object> terms,
			String nextAction, boolean repeat, int laterInSeries, String checkInCode, PendingChange pendingChange) {
	}

	/** A move the guest asked for and staff have not decided yet. {@code difference} in centavos. */
	public record PendingChange(String spaceName, LocalDate date, LocalTime start, LocalTime end, long difference,
			Instant requestedAt) {
	}

}
