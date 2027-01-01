package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.application.ContactCheckService.CheckStarted;
import com.venora.api.booking.domain.BookingLink;
import com.venora.api.booking.domain.BookingLinkRepository;
import com.venora.api.booking.domain.ContactCheck;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.business.application.BusinessService;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.config.VenoraProperties;
import com.venora.api.customer.application.Contacts;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.ratelimit.RateLimiter;
import com.venora.api.shared.security.Tokens;
import com.venora.api.venue.application.PublicVenueService;

/**
 * Changes a guest makes without an account. A cancellation needs a code sent to the contact saved on the booking, and
 * a lost link is replaced after the guest proves the contact. Answers never reveal whether a reference exists.
 */
@Service
public class GuestChangeService {

	private final ReservationRepository reservations;

	private final BookingLinkRepository links;

	private final ContactCheckService checks;

	private final FrontDeskService desk;

	private final CustomerService customers;

	private final BusinessService businesses;

	private final PublicVenueService venues;

	private final RateLimiter limiter;

	private final VenoraProperties properties;

	private final ReservationQueries queries;

	private final Clock clock;

	GuestChangeService(ReservationRepository reservations, BookingLinkRepository links, ContactCheckService checks,
			FrontDeskService desk, CustomerService customers, BusinessService businesses, PublicVenueService venues,
			RateLimiter limiter, VenoraProperties properties, ReservationQueries queries, Clock clock) {
		this.queries = queries;
		this.reservations = reservations;
		this.links = links;
		this.checks = checks;
		this.desk = desk;
		this.customers = customers;
		this.businesses = businesses;
		this.venues = venues;
		this.limiter = limiter;
		this.properties = properties;
		this.clock = clock;
	}

	/** Sends a code to the booking's saved email (or phone) before the guest may cancel. */
	@Transactional
	public CheckStarted startCancel(String token) {
		Reservation r = byLink(token);
		limiter.check("change:" + r.getId(), 5, Duration.ofHours(1));
		CustomerView guest = customers.get(r.getBusinessId(), r.getCustomerId());
		boolean email = guest.email() != null;
		return checks.issue(r.getBusinessId(), businesses.get(r.getBusinessId()).name(), guest.id(),
				email ? ContactCheck.Channel.EMAIL : ContactCheck.Channel.PHONE, email ? guest.email() : guest.phone(),
				ContactCheck.Purpose.CHANGE, true);
	}

	/** Cancels after the code was verified. Inside the cutoff the deposit is kept as a fee. */
	@Transactional
	public CancelByGuest cancel(String token, UUID checkId, String reason, boolean andLaterDates) {
		Reservation r = reservations.lockById(byLink(token).getId()).orElseThrow();
		ContactCheck check = checks.requireUsable(checkId, r.getBusinessId(), ContactCheck.Purpose.CHANGE);
		if (!r.getCustomerId().equals(check.getCustomerId())) {
			throw ApiException.conflict("contact_not_verified", "Verify the contact saved on this booking.");
		}
		check.use(clock.instant());
		String text = reason == null || reason.isBlank() ? "Canceled by the guest" : reason.strip();
		List<Reservation> later = andLaterDates ? queries.laterInSeries(r) : List.of();
		FrontDeskService.Outcome out = desk.cancel(r, text, false, null, "guest");
		long fee = out.fee();
		long refundDue = out.refundDue();
		List<String> alsoCanceled = new ArrayList<>();
		for (Reservation next : later) {
			FrontDeskService.Outcome o = desk.cancel(reservations.lockById(next.getId()).orElseThrow(), text, false,
					null, "guest");
			fee += o.fee();
			refundDue += o.refundDue();
			alsoCanceled.add(next.getReference());
		}
		return new CancelByGuest(r.getReference(), r.getState().value(), fee, refundDue, alsoCanceled);
	}

	/**
	 * Starts replacing a lost link. The answer is the same whether or not the reference and contact match; only a
	 * match sends a code.
	 */
	@Transactional
	public CheckStarted startRecovery(String slug, String reference, String destination, String clientAddress) {
		BusinessView business = venues.publishedBusiness(slug);
		boolean email = destination != null && destination.contains("@");
		String normalized = email ? Contacts.email(destination, "destination") : Contacts.phone(destination, "destination");
		if (normalized == null) {
			throw ApiException.invalidField("destination", "Enter the email or phone used for the booking.");
		}
		limiter.check("recover-ip:" + clientAddress, 20, Duration.ofHours(1));
		limiter.check("recover:" + business.id() + ":" + normalized, 5, Duration.ofHours(1));
		Optional<Reservation> found = find(business.id(), reference);
		UUID customerId = found.map(Reservation::getCustomerId).orElse(null);
		boolean match = found.isPresent() && matches(customers.get(business.id(), customerId), normalized);
		return checks.issue(business.id(), business.name(), match ? customerId : null,
				email ? ContactCheck.Channel.EMAIL : ContactCheck.Channel.PHONE, normalized,
				ContactCheck.Purpose.LINK_RECOVERY, match);
	}

	/** After the code was verified: revokes the old links and issues a new one. */
	@Transactional
	public RecoveredLink completeRecovery(UUID checkId, String reference) {
		ContactCheck check = checks.requireUsable(checkId, null, ContactCheck.Purpose.LINK_RECOVERY);
		Reservation r = find(check.getBusinessId(), reference)
			.filter(found -> found.getCustomerId().equals(check.getCustomerId()))
			.orElseThrow(() -> ApiException.conflict("contact_not_verified", "Verify the contact saved on this booking."));
		Instant now = clock.instant();
		check.use(now);
		links.findByReservationId(r.getId()).forEach(l -> l.revoke(now));
		String token = Tokens.newToken();
		links.save(new BookingLink(r.getBusinessId(), r.getId(), check.getId(), Tokens.digest(token),
				r.getEndsAt().plus(HoldService.LINK_KEPT_AFTER_PLAY)));
		String base = properties.web().baseUrl();
		return new RecoveredLink(r.getReference(), token, base + "/booking/" + token);
	}

	private Optional<Reservation> find(UUID businessId, String reference) {
		if (reference == null || reference.isBlank()) {
			throw ApiException.invalidField("reference", "Enter the booking reference.");
		}
		return reservations.findByBusinessIdAndReference(businessId, reference.strip().toUpperCase());
	}

	private static boolean matches(CustomerView guest, String destination) {
		return destination.equals(guest.email()) || destination.equals(guest.phone());
	}

	Reservation byLink(String token) {
		BookingLink link = links.findByTokenDigest(Tokens.digest(token == null ? "" : token))
			.filter(l -> l.isUsable(clock.instant()))
			.orElseThrow(() -> ApiException.notFound("Booking"));
		return reservations.findById(link.getReservationId()).orElseThrow();
	}

	/** {@code fee} and {@code refundDue} add up every booking canceled, including {@code alsoCanceled}. */
	public record CancelByGuest(String reference, String state, long fee, long refundDue, List<String> alsoCanceled) {
	}

	public record RecoveredLink(String reference, String linkToken, String bookingUrl) {
	}

}
