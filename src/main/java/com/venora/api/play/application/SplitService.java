package com.venora.api.play.application;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.BookingEvents;
import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.booking.application.BookingLifecycle.BookingRef;
import com.venora.api.booking.application.ReservationBalances;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BusinessService;
import com.venora.api.config.VenoraProperties;
import com.venora.api.payment.application.PaymentEvents;
import com.venora.api.payment.application.PaymentService;
import com.venora.api.payment.application.PaymentService.ProofInput;
import com.venora.api.play.domain.Contribution;
import com.venora.api.play.domain.ContributionRepository;
import com.venora.api.play.domain.SplitShare;
import com.venora.api.play.domain.SplitShareRepository;
import com.venora.api.platform.application.RequestKeys;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.Tokens;
import com.venora.api.venue.application.SpaceService;

/**
 * Splitting a booking's price among players. The organizer (whoever holds the booking's private link) makes shares,
 * each with its own link. A venue share is paid with a proof the staff verify and becomes one payment of the
 * booking, counted once; an organizer share is money owed to the organizer, which only the organizer records, and
 * never changes what the venue is owed. Links are shown once; a new link replaces the old one.
 */
@Service
public class SplitService {

	static final int MAX_SHARES = 30;

	private static final Set<String> SPLITTABLE = Set.of("held", "under_review", "confirmed", "checked_in");

	private final SplitShareRepository shares;

	private final ContributionRepository contributions;

	private final BookingLifecycle lifecycle;

	private final ReservationBalances balances;

	private final PaymentService payments;

	private final BusinessService businesses;

	private final BranchService branches;

	private final SpaceService spaces;

	private final BusinessAccess access;

	private final RequestKeys requestKeys;

	private final VenoraProperties properties;

	private final Clock clock;

	SplitService(SplitShareRepository shares, ContributionRepository contributions, BookingLifecycle lifecycle,
			ReservationBalances balances, PaymentService payments, BusinessService businesses, BranchService branches,
			SpaceService spaces, BusinessAccess access, RequestKeys requestKeys, VenoraProperties properties,
			Clock clock) {
		this.shares = shares;
		this.contributions = contributions;
		this.lifecycle = lifecycle;
		this.balances = balances;
		this.payments = payments;
		this.businesses = businesses;
		this.branches = branches;
		this.spaces = spaces;
		this.access = access;
		this.requestKeys = requestKeys;
		this.properties = properties;
		this.clock = clock;
	}

	// ----- The organizer, by the booking's private link

	/**
	 * Adds shares to a booking. Open venue shares together never exceed what is still due, so a player is never
	 * asked for more than the booking needs; organizer shares are capped at the booking's total.
	 */
	@Transactional
	public SplitCreated create(String bookingToken, SplitRequest in) {
		BookingRef ref = lifecycle.lockForLink(bookingToken);
		if (!SPLITTABLE.contains(ref.state())) {
			throw ApiException.conflict("invalid_state", "Only an upcoming or current booking can be split.");
		}
		SplitShare.Recipient recipient = SplitShare.Recipient.of(in.recipient());
		if (recipient == null) {
			throw ApiException.invalidField("recipient", "Choose who collects: venue or organizer.");
		}
		List<ShareInput> wanted = in.shares() == null ? List.of() : in.shares();
		if (wanted.isEmpty()) {
			throw ApiException.invalidField("shares", "Add at least one share.");
		}
		List<SplitShare> existing = shares.findByReservationIdOrderByCreatedAt(ref.id());
		long open = existing.stream().filter(s -> s.getState() != SplitShare.State.CANCELED).count();
		if (open + wanted.size() > MAX_SHARES) {
			throw ApiException.invalidField("shares", "A booking can be split into at most " + MAX_SHARES + " shares.");
		}
		for (int i = 0; i < wanted.size(); i++) {
			ShareInput s = wanted.get(i);
			String label = s.label() == null ? "" : s.label().strip();
			if (label.isEmpty() || label.length() > 80) {
				throw ApiException.invalidField("shares[" + i + "].label", "Name each share (up to 80 characters).");
			}
			if (s.amount() == null || s.amount() <= 0) {
				throw ApiException.invalidField("shares[" + i + "].amount", "Enter an amount above zero.");
			}
		}
		long asked = wanted.stream().mapToLong(ShareInput::amount).sum();
		if (recipient == SplitShare.Recipient.VENUE) {
			long due = balances.of(ref.id(), ref.total()).balance();
			long alreadyAsked = existing.stream()
				.filter(s -> s.getRecipient() == SplitShare.Recipient.VENUE && s.getState() == SplitShare.State.OPEN)
				.mapToLong(SplitShare::getAmountDue)
				.sum();
			if (asked + alreadyAsked > due) {
				throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "shares_exceed_balance",
						"These shares add up to more than is still due to the venue.",
						Map.of("due", Math.max(due, 0), "alreadyAsked", alreadyAsked));
			}
		}
		else if (asked > ref.total()) {
			throw ApiException.invalidField("shares", "These shares add up to more than the booking's price.");
		}
		Instant expires = ref.endsAt().plus(java.time.Duration.ofDays(30));
		List<CreatedShare> created = new ArrayList<>();
		for (ShareInput s : wanted) {
			String token = Tokens.newToken();
			SplitShare share = shares.save(new SplitShare(ref.businessId(), ref.id(), s.label().strip(), s.amount(),
					recipient, Tokens.digest(token), expires));
			created.add(new CreatedShare(share.getId(), share.getLabel(), share.getAmountDue(), link(token)));
		}
		shares.flush();
		return new SplitCreated(created, organizerView(ref));
	}

	@Transactional(readOnly = true)
	public SplitView forOrganizer(String bookingToken) {
		return organizerView(lifecycle.forLink(bookingToken));
	}

	/** Cancels an open share nobody has paid; a proof waiting for staff keeps it. */
	@Transactional
	public SplitView cancel(String bookingToken, UUID shareId) {
		BookingRef ref = lifecycle.lockForLink(bookingToken);
		SplitShare share = ownShare(ref, shareId);
		if (contributions.existsByShareIdAndState(share.getId(), Contribution.State.SUBMITTED)) {
			throw ApiException.conflict("share_under_review",
					"A payment for this share is waiting for the venue to check it.");
		}
		share.cancel();
		return organizerView(ref);
	}

	/** A new link for an open share; the old one stops working. */
	@Transactional
	public CreatedShare newLink(String bookingToken, UUID shareId) {
		BookingRef ref = lifecycle.lockForLink(bookingToken);
		SplitShare share = ownShare(ref, shareId);
		String token = Tokens.newToken();
		share.newLink(Tokens.digest(token));
		return new CreatedShare(share.getId(), share.getLabel(), share.getAmountDue(), link(token));
	}

	/** The organizer records that a player paid them. It never counts toward the venue's balance. */
	@Transactional
	public SplitView receivedByOrganizer(String bookingToken, UUID shareId, String payerName, String reference) {
		BookingRef ref = lifecycle.lockForLink(bookingToken);
		SplitShare share = ownShare(ref, shareId);
		organizerReceived(share, requireName(payerName), reference, null);
		return organizerView(ref);
	}

	/**
	 * The organizer received a share's money. A payment the player already reported is confirmed; otherwise the
	 * organizer's own record is added. Never counts toward the venue's balance.
	 */
	void organizerReceived(SplitShare share, String payerName, String reference, UUID by) {
		if (share.getRecipient() != SplitShare.Recipient.ORGANIZER) {
			throw ApiException.conflict("venue_share",
					"The venue verifies payments for this share. The player sends a proof to the venue.");
		}
		if (share.getState() != SplitShare.State.OPEN) {
			throw ApiException.conflict("share_closed", "This share is already " + share.getState().value() + ".");
		}
		var reported = contributions.findByShareIdInOrderByCreatedAt(List.of(share.getId()))
			.stream()
			.filter(c -> c.getState() == Contribution.State.SUBMITTED)
			.findFirst();
		if (reported.isPresent()) {
			reported.get().confirmByOrganizer(by, clock.instant());
		}
		else {
			contributions.save(Contribution.toOrganizer(share, payerName, clean(reference), by, clock.instant()));
		}
		share.paid();
	}

	// ----- The player, by the share's own link

	@Transactional(readOnly = true)
	public ShareView share(String shareToken) {
		SplitShare share = shares.findByTokenDigest(Tokens.digest(shareToken == null ? "" : shareToken))
			.orElseThrow(() -> ApiException.notFound("Share"));
		BookingRef ref = lifecycle.refs(List.of(share.getReservationId())).get(share.getReservationId());
		var business = businesses.get(share.getBusinessId());
		var branch = branches.get(share.getBusinessId(), ref.branchId());
		ZoneId zone = branch.zone();
		List<Contribution> paid = contributions.findByShareIdInOrderByCreatedAt(List.of(share.getId()));
		boolean waiting = paid.stream().anyMatch(c -> c.getState() == Contribution.State.SUBMITTED);
		String lastRejected = paid.isEmpty() || paid.getLast().getState() != Contribution.State.REJECTED ? null
				: "The venue could not confirm the last payment. Check the amount and reference, then send it again.";
		String state = share.getState() == SplitShare.State.OPEN && isClosed(ref, share) ? "closed"
				: waiting ? "under_review" : share.getState().value();
		return new ShareView(share.getLabel(), share.getAmountDue(), share.getRecipient().value(), state,
				business.name(), branch.name(), branch.timeZone(), spaces.find(ref.spaceId()).name(),
				ref.startsAt().atZone(zone).toLocalDate(), ref.startsAt().atZone(zone).toLocalTime(),
				ref.endsAt().atZone(zone).toLocalTime(),
				share.getRecipient() == SplitShare.Recipient.VENUE ? business.paymentInstructions() : null,
				lastRejected);
	}

	/**
	 * A player's proof for a venue share. Idempotent by request key; while one proof waits for staff, another is
	 * refused.
	 */
	@Transactional
	public ShareView submitProof(String shareToken, ShareProof in, MultipartFile file, String requestKey) {
		SplitShare share = shares.lockByTokenDigest(Tokens.digest(shareToken == null ? "" : shareToken))
			.orElseThrow(() -> ApiException.notFound("Share"));
		venueProof(share, in, file, requestKey, null);
		return share(shareToken);
	}

	/**
	 * A transfer proof for a venue share, as a payment attempt in the venue's proof queue. Idempotent by request key;
	 * while one proof waits for staff, another is refused. {@code payerName} null takes it from the input.
	 */
	UUID venueProof(SplitShare share, ShareProof in, MultipartFile file, String requestKey, String payerName) {
		var key = new RequestKeys.Key(share.getBusinessId(), null, "share:" + share.getId(), "proof", requestKey);
		return requestKeys.once(key, in, UUID.class, () -> {
			if (share.getRecipient() != SplitShare.Recipient.VENUE) {
				throw ApiException.conflict("organizer_share",
						"Pay the organizer directly. They record it for this share.");
			}
			BookingRef ref = lifecycle.lock(share.getReservationId());
			if (share.getState() != SplitShare.State.OPEN || isClosed(ref, share)) {
				throw ApiException.conflict("share_closed", "This share no longer takes payments.");
			}
			if (contributions.existsByShareIdAndState(share.getId(), Contribution.State.SUBMITTED)) {
				throw ApiException.conflict("share_under_review",
						"A payment for this share is already waiting for the venue to check it.");
			}
			String payer = payerName != null ? payerName : requireName(in.payerName());
			var attempt = payments.submitShareProof(ref.id(),
					new ProofInput(in.method(), share.getAmountDue(), in.reference()), file);
			contributions.save(Contribution.toVenue(share, attempt.id(), payer, clean(in.reference())));
			return attempt.id();
		});
	}

	// ----- Staff

	/** The shares of one booking for staff who can see the calendar at its branch. */
	@Transactional(readOnly = true)
	public List<StaffShareView> forStaff(UUID businessId, UUID reservationId) {
		BookingRef ref = lifecycle.refs(List.of(reservationId)).get(reservationId);
		if (ref == null || !ref.businessId().equals(businessId)) {
			throw ApiException.notFound("Booking");
		}
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, ref.branchId());
		return shareViews(shares.findByReservationIdOrderByCreatedAt(reservationId)).stream()
			.map(v -> new StaffShareView(v.id(), v.label(), v.amountDue(), v.recipient(), v.state(), v.contributions()))
			.toList();
	}

	// ----- Events

	/** Staff decided on a share's proof: approved is one payment and the share is paid; rejected reopens it. */
	@EventListener
	void on(PaymentEvents.AttemptReviewed event) {
		contributions.findByAttemptId(event.attemptId()).ifPresent(c -> {
			if (event.approved()) {
				c.confirm(event.paymentId(), clock.instant());
				shares.lockById(c.getShareId()).ifPresent(SplitShare::paid);
			}
			else {
				c.reject();
			}
		});
	}

	/** A canceled or expired booking takes no more share payments; verified money follows the refund rules. */
	@EventListener
	void on(BookingEvents.Canceled event) {
		closeOpen(event.reservationId());
	}

	@EventListener
	void on(BookingEvents.Expired event) {
		closeOpen(event.reservationId());
	}

	private void closeOpen(UUID reservationId) {
		shares.findByReservationIdAndStateIn(reservationId, EnumSet.of(SplitShare.State.OPEN))
			.stream()
			.filter(s -> !contributions.existsByShareIdAndState(s.getId(), Contribution.State.SUBMITTED))
			.forEach(SplitShare::cancel);
	}

	// ----- Helpers

	private SplitView organizerView(BookingRef ref) {
		var balance = balances.of(ref.id(), ref.total());
		return new SplitView(ref.reference(), ref.total(), balance.paid(), balance.balance(),
				shareViews(shares.findByReservationIdOrderByCreatedAt(ref.id())));
	}

	List<OrganizerShareView> shareViews(List<SplitShare> list) {
		Map<UUID, List<Contribution>> byShare = list.isEmpty() ? Map.of()
				: contributions.findByShareIdInOrderByCreatedAt(list.stream().map(SplitShare::getId).toList())
					.stream()
					.collect(Collectors.groupingBy(Contribution::getShareId));
		return list.stream().map(s -> {
			List<Contribution> paid = byShare.getOrDefault(s.getId(), List.of());
			boolean waiting = paid.stream().anyMatch(c -> c.getState() == Contribution.State.SUBMITTED);
			return new OrganizerShareView(s.getId(), s.getLabel(), s.getAmountDue(), s.getRecipient().value(),
					waiting ? "under_review" : s.getState().value(),
					paid.stream()
						.map(c -> new ContributionView(c.getPayerName(), c.getAmount(), c.getRecipient().value(),
								c.getState().value(), c.getReference(), c.getCreatedAt(), c.getPaidAt()))
						.toList());
		}).toList();
	}

	private SplitShare ownShare(BookingRef ref, UUID shareId) {
		return shares.lockById(shareId)
			.filter(s -> s.getReservationId().equals(ref.id()))
			.orElseThrow(() -> ApiException.notFound("Share"));
	}

	boolean isClosed(BookingRef ref, SplitShare share) {
		return !SPLITTABLE.contains(ref.state()) || !clock.instant().isBefore(share.getExpiresAt());
	}

	private String link(String token) {
		return properties.web().baseUrl() + "/share/" + token;
	}

	private static String requireName(String name) {
		String n = name == null ? "" : name.strip();
		if (n.isEmpty() || n.length() > 120) {
			throw ApiException.invalidField("payerName", "Enter the payer's name.");
		}
		return n;
	}

	static String clean(String value) {
		return value == null || value.isBlank() ? null : value.strip();
	}

	public record ShareInput(String label, Long amount) {
	}

	/** {@code recipient}: venue or organizer, for every share in the request. */
	public record SplitRequest(String recipient, List<ShareInput> shares) {
	}

	/** {@code link} is shown once. */
	public record CreatedShare(UUID id, String label, long amountDue, String link) {
	}

	public record SplitCreated(List<CreatedShare> created, SplitView split) {
	}

	public record ContributionView(String payerName, long amount, String recipient, String state, String reference,
			Instant sentAt, Instant paidAt) {
	}

	/** {@code state}: open, under_review, paid or canceled. */
	public record OrganizerShareView(UUID id, String label, long amountDue, String recipient, String state,
			List<ContributionView> contributions) {
	}

	/** {@code balance}: what the venue is still owed; organizer shares never change it. */
	public record SplitView(String reference, long total, long paidToVenue, long balance,
			List<OrganizerShareView> shares) {
	}

	public record StaffShareView(UUID id, String label, long amountDue, String recipient, String state,
			List<ContributionView> contributions) {
	}

	public record ShareProof(String payerName, String method, String reference) {
	}

	/**
	 * What a player sees on the share's link: the venue, time and amount, and for a venue share how to pay. No
	 * details of the organizer or other players.
	 */
	public record ShareView(String label, long amountDue, String recipient, String state, String venueName,
			String branchName, String timeZone, String spaceName, java.time.LocalDate date, java.time.LocalTime start,
			java.time.LocalTime end, Map<String, Object> paymentInstructions, String notice) {
	}

}
