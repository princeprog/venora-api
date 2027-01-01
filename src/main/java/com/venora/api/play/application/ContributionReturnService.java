package com.venora.api.play.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.payment.application.PaymentEvents;
import com.venora.api.payment.application.RefundService;
import com.venora.api.payment.application.RefundService.RefundInput;
import com.venora.api.payment.application.RefundService.RefundView;
import com.venora.api.play.domain.Contribution;
import com.venora.api.play.domain.ContributionRepository;
import com.venora.api.play.domain.ContributionReturn;
import com.venora.api.play.domain.ContributionReturnRepository;
import com.venora.api.play.domain.Game;
import com.venora.api.play.domain.GameParticipant;
import com.venora.api.play.domain.GameParticipantRepository;
import com.venora.api.play.domain.PlayerProfile;
import com.venora.api.play.domain.SplitShare;
import com.venora.api.play.domain.SplitShareRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;

/**
 * Giving back a player's contribution, up to what they paid, by whoever received it. The organizer returns money
 * paid to them and records it. Money paid to the venue goes back only through a venue refund of that payment, which
 * staff approve and pay out as usual; the return follows the refund. The two never mix.
 */
@Service
public class ContributionReturnService {

	private static final Set<String> OPEN_REFUND = Set.of("pending", "approved");

	private final ContributionReturnRepository returns;

	private final ContributionRepository contributions;

	private final SplitShareRepository shares;

	private final GameParticipantRepository participants;

	private final PlayerProfileService profiles;

	private final RosterService roster;

	private final RefundService refunds;

	private final BookingLifecycle lifecycle;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	private final Clock clock;

	ContributionReturnService(ContributionReturnRepository returns, ContributionRepository contributions,
			SplitShareRepository shares, GameParticipantRepository participants, PlayerProfileService profiles,
			RosterService roster, RefundService refunds, BookingLifecycle lifecycle, BusinessAccess access,
			ActivityRecorder activity, Clock clock) {
		this.returns = returns;
		this.contributions = contributions;
		this.shares = shares;
		this.participants = participants;
		this.profiles = profiles;
		this.roster = roster;
		this.refunds = refunds;
		this.lifecycle = lifecycle;
		this.access = access;
		this.activity = activity;
		this.clock = clock;
	}

	// ----- The player

	/**
	 * A player asks for a confirmed payment back, once they are off the list or the game is canceled. A venue
	 * payment that already has an open refund (from the booking's cancellation) follows that refund.
	 */
	@Transactional
	public void request(UUID gameId, UUID contributionId, String reason) {
		PlayerProfile me = profiles.require();
		Game game = roster.lock(gameId);
		GameParticipant p = participants.findByGameIdAndPlayerId(game.getId(), me.getId())
			.orElseThrow(() -> ApiException.conflict("not_in_game", "You are not on this game's list."));
		if (p.active() && game.getState() != Game.State.CANCELED) {
			throw ApiException.conflict("still_playing",
					"Leave the game first, or wait until the organizer cancels it.");
		}
		String why = reason == null ? "" : reason.strip();
		if (why.isEmpty() || why.length() > 500) {
			throw ApiException.invalidField("reason", "Say why you are asking for the money back.");
		}
		Contribution c = contributionId == null ? null : contributions.findById(contributionId)
			.filter(x -> shares.findById(x.getShareId())
				.map(s -> p.getId().equals(s.getParticipantId()))
				.orElse(false))
			.orElse(null);
		if (c == null) {
			throw ApiException.invalidField("contributionId", "Choose one of your payments for this game.");
		}
		if (c.getState() != Contribution.State.CONFIRMED) {
			throw ApiException.conflict("not_paid", "Only a confirmed payment can be returned.");
		}
		if (returns.existsLive(c.getId())) {
			throw ApiException.conflict("return_exists", "You have already asked for this payment back.");
		}
		ContributionReturn r = returns.save(new ContributionReturn(c.getBusinessId(), c.getId(), c.getAmount(), why,
				me.getUserId()));
		if (c.getRecipient() == SplitShare.Recipient.VENUE) {
			followOpenRefund(r, c, linkedRefunds(List.of(c.getPaymentId())));
		}
	}

	// ----- The organizer, for money paid to them

	/** The organizer sent the money back; returns the game's id. */
	@Transactional
	public UUID completeByOrganizer(UUID returnId, String reference) {
		UUID gameId = returns.findGameId(returnId).orElseThrow(() -> ApiException.notFound("Return"));
		ContributionReturn r = organizerReturn(gameId, returnId);
		String ref = reference == null || reference.isBlank() ? null : reference.strip();
		if (ref != null && ref.length() > 100) {
			throw ApiException.invalidField("reference", "Keep the reference under 100 characters.");
		}
		r.completed(ref, clock.instant());
		return gameId;
	}

	/** The organizer keeps the money under the game's terms, with a note; returns the game's id. */
	@Transactional
	public UUID declineByOrganizer(UUID returnId, String note) {
		UUID gameId = returns.findGameId(returnId).orElseThrow(() -> ApiException.notFound("Return"));
		ContributionReturn r = organizerReturn(gameId, returnId);
		r.declined(requireNote(note), clock.instant());
		return gameId;
	}

	// ----- Staff, for money paid to the venue

	/** Returns of venue payments at the caller's branches; without a status, the open ones. */
	@Transactional(readOnly = true)
	public List<StaffReturnView> list(UUID businessId, String status) {
		AccessContext ctx = access.require(businessId, Permissions.BOOKINGS_MANAGE);
		Set<ContributionReturn.Status> statuses = status == null || status.isBlank()
				? EnumSet.of(ContributionReturn.Status.REQUESTED, ContributionReturn.Status.REFUNDING)
				: EnumSet.of(parse(status));
		List<ContributionReturn> list = returns.findByBusinessIdAndStatusInOrderByCreatedAt(businessId, statuses);
		Map<UUID, Contribution> byId = contributions
			.findAllById(list.stream().map(ContributionReturn::getContributionId).toList())
			.stream()
			.collect(Collectors.toMap(Contribution::getId, Function.identity()));
		Map<UUID, SplitShare> shareById = shares
			.findAllById(byId.values().stream().map(Contribution::getShareId).collect(Collectors.toSet()))
			.stream()
			.collect(Collectors.toMap(SplitShare::getId, Function.identity()));
		var refs = lifecycle.refs(shareById.values().stream().map(SplitShare::getReservationId).toList());
		return list.stream().filter(r -> {
			Contribution c = byId.get(r.getContributionId());
			return c.getRecipient() == SplitShare.Recipient.VENUE;
		}).map(r -> {
			Contribution c = byId.get(r.getContributionId());
			var ref = refs.get(shareById.get(c.getShareId()).getReservationId());
			return ctx.canAccessBranch(ref.branchId()) ? new StaffReturnView(r.getId(), ref.id(), ref.reference(),
					ref.branchId(), c.getPayerName(), c.getPaymentId(), r.getAmount(), r.getReason(),
					r.getStatus().value(), r.getRefundId(), r.getDecisionNote(), r.getCreatedAt(), r.getProcessedAt())
					: null;
		}).filter(v -> v != null).toList();
	}

	/**
	 * Opens a venue refund of the contribution's payment for the amount asked; the return completes when staff pay
	 * it out. Idempotent by request key, like any refund.
	 */
	@Transactional
	public StaffReturnView refund(UUID businessId, UUID returnId, String recipientRef, String requestKey) {
		ContributionReturn r = staffReturn(businessId, returnId);
		Contribution c = contributions.findById(r.getContributionId()).orElseThrow();
		if (r.getStatus() == ContributionReturn.Status.REQUESTED) {
			UUID reservationId = shares.findById(c.getShareId()).orElseThrow().getReservationId();
			RefundView refund = refunds.request(reservationId, new RefundInput(c.getPaymentId(), r.getAmount(),
					recipientRef, clip("Venora Play return: " + r.getReason())), requestKey);
			r.refunding(refund.id(), refund.amount());
			activity.record(businessId, "play_return.refunding", "contribution_return", r.getId(),
					Map.of("status", "requested"), Map.of("status", "refunding", "refundId", refund.id().toString()),
					null);
		}
		else if (r.getStatus() != ContributionReturn.Status.REFUNDING) {
			throw ApiException.conflict("return_closed", "This return is already " + r.getStatus().value() + ".");
		}
		var share = shares.findById(c.getShareId()).orElseThrow();
		var ref = lifecycle.refs(List.of(share.getReservationId())).get(share.getReservationId());
		return new StaffReturnView(r.getId(), ref.id(), ref.reference(), ref.branchId(), c.getPayerName(),
				c.getPaymentId(), r.getAmount(), r.getReason(), r.getStatus().value(), r.getRefundId(),
				r.getDecisionNote(), r.getCreatedAt(), r.getProcessedAt());
	}

	@Transactional
	public void declineByStaff(UUID businessId, UUID returnId, String note) {
		ContributionReturn r = staffReturn(businessId, returnId);
		String why = requireNote(note);
		r.declined(why, clock.instant());
		activity.record(businessId, "play_return.declined", "contribution_return", r.getId(),
				Map.of("status", "requested"), Map.of("status", "declined"), why);
	}

	// ----- Events

	/** A venue refund a return waits on was paid out, rejected or failed. */
	@EventListener
	void on(PaymentEvents.RefundSettled e) {
		returns.findByRefundIdIn(List.of(e.refundId()))
			.stream()
			.filter(r -> r.getStatus() == ContributionReturn.Status.REFUNDING)
			.forEach(r -> {
				switch (e.outcome()) {
					case "completed" -> r.completed(e.note(), clock.instant());
					case "rejected" -> r.refundRejected(e.note(), clock.instant());
					case "failed" -> r.refundFailed();
					default -> {
					}
				}
			});
	}

	/**
	 * A canceled game puts every confirmed payment up for return. Money paid to the organizer is always returned
	 * by them. A venue payment is reviewed only when the booking itself is gone: it follows the refund the
	 * cancellation opened, or waits for staff. When only the game is canceled the court stays booked, so venue
	 * payments follow the venue's rules and a player asks for them.
	 */
	void openForCanceledGame(Game game, List<GameParticipant> all, String reason, boolean bookingGone) {
		List<SplitShare> list = all.isEmpty() ? List.of()
				: shares.findByParticipantIdInOrderByCreatedAt(all.stream().map(GameParticipant::getId).toList());
		if (list.isEmpty()) {
			return;
		}
		List<Contribution> paid = contributions
			.findByShareIdInOrderByCreatedAt(list.stream().map(SplitShare::getId).toList())
			.stream()
			.filter(c -> c.getState() == Contribution.State.CONFIRMED)
			.filter(c -> bookingGone || c.getRecipient() == SplitShare.Recipient.ORGANIZER)
			.filter(c -> !returns.existsLive(c.getId()))
			.toList();
		List<UUID> payments = paid.stream().map(Contribution::getPaymentId).filter(id -> id != null).toList();
		OpenRefunds open = linkedRefunds(payments);
		for (Contribution c : paid) {
			ContributionReturn r = returns.save(new ContributionReturn(c.getBusinessId(), c.getId(), c.getAmount(),
					clip("The game was canceled: " + reason), null));
			if (c.getRecipient() == SplitShare.Recipient.VENUE) {
				followOpenRefund(r, c, open);
			}
		}
	}

	/** How a return shows: the venue refund it follows decides. */
	GameService.ReturnView view(ContributionReturn r) {
		return r == null ? null
				: new GameService.ReturnView(r.getId(), r.getAmount(), r.getReason(), r.getStatus().value(),
						r.getDecisionNote(), r.getCreatedAt(), r.getProcessedAt());
	}

	// ----- Helpers

	/** Refunds of these payments that no return follows yet. */
	private OpenRefunds linkedRefunds(Collection<UUID> paymentIds) {
		List<RefundView> list = refunds.byPayments(paymentIds);
		Set<UUID> taken = returns.findByRefundIdIn(list.stream().map(RefundView::id).toList())
			.stream()
			.map(ContributionReturn::getRefundId)
			.collect(Collectors.toCollection(HashSet::new));
		return new OpenRefunds(list, taken);
	}

	private void followOpenRefund(ContributionReturn r, Contribution c, OpenRefunds open) {
		open.refunds()
			.stream()
			.filter(f -> f.paymentId().equals(c.getPaymentId()) && !open.taken().contains(f.id()))
			.filter(f -> OPEN_REFUND.contains(f.state()) || "completed".equals(f.state()))
			.findFirst()
			.ifPresent(f -> {
				open.taken().add(f.id());
				r.refunding(f.id(), Math.min(f.amount(), c.getAmount()));
				if ("completed".equals(f.state())) {
					r.completed(f.reference(), clock.instant());
				}
			});
	}

	private ContributionReturn organizerReturn(UUID gameId, UUID returnId) {
		roster.organizerLock(gameId);
		ContributionReturn r = returns.lockById(returnId).orElseThrow();
		Contribution c = contributions.findById(r.getContributionId()).orElseThrow();
		if (c.getRecipient() != SplitShare.Recipient.ORGANIZER) {
			throw ApiException.conflict("venue_contribution",
					"This payment went to the venue. The venue returns it through a refund.");
		}
		return r;
	}

	private ContributionReturn staffReturn(UUID businessId, UUID returnId) {
		ContributionReturn r = returns.lockById(returnId)
			.filter(x -> x.getBusinessId().equals(businessId))
			.orElseThrow(() -> ApiException.notFound("Return"));
		Contribution c = contributions.findById(r.getContributionId()).orElseThrow();
		if (c.getRecipient() != SplitShare.Recipient.VENUE) {
			throw ApiException.notFound("Return");
		}
		var ref = lifecycle.refs(List.of(shares.findById(c.getShareId()).orElseThrow().getReservationId()))
			.values()
			.iterator()
			.next();
		access.require(businessId, Permissions.BOOKINGS_MANAGE, ref.branchId());
		return r;
	}

	private static String requireNote(String note) {
		String n = note == null ? "" : note.strip();
		if (n.isEmpty() || n.length() > 500) {
			throw ApiException.invalidField("note", "Say why the money is not returned.");
		}
		return n;
	}

	private static String clip(String text) {
		return text.length() <= 500 ? text : text.substring(0, 500);
	}

	private static ContributionReturn.Status parse(String status) {
		for (ContributionReturn.Status s : ContributionReturn.Status.values()) {
			if (s.value().equals(status)) {
				return s;
			}
		}
		throw ApiException.invalidField("status", "Use requested, refunding, completed or declined.");
	}

	private record OpenRefunds(List<RefundView> refunds, Set<UUID> taken) {
	}

	/** A return of money a player paid the venue, for staff. {@code refundId}: the venue refund it follows. */
	public record StaffReturnView(UUID id, UUID reservationId, String reference, UUID branchId, String payerName,
			UUID paymentId, long amount, String reason, String status, UUID refundId, String note,
			Instant requestedAt, Instant processedAt) {
	}

}
