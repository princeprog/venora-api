package com.venora.api.play.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.booking.application.BookingLifecycle.BookingRef;
import com.venora.api.booking.application.ReservationBalances;
import com.venora.api.play.domain.Contribution;
import com.venora.api.play.domain.ContributionRepository;
import com.venora.api.play.domain.Game;
import com.venora.api.play.domain.GameParticipant;
import com.venora.api.play.domain.GameParticipant.State;
import com.venora.api.play.domain.GameParticipantRepository;
import com.venora.api.play.domain.GameRepository;
import com.venora.api.play.domain.PlayerOffer;
import com.venora.api.play.domain.PlayerOfferRepository;
import com.venora.api.play.domain.PlayerProfile;
import com.venora.api.play.domain.SplitShare;
import com.venora.api.play.domain.SplitShareRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.Tokens;

/**
 * A game's roster: requests, places, the player queue and offers. Places are counted as joined players plus live
 * offers, under a lock on the game's row, so the roster never goes over the limit. When a place frees up, the first
 * player in the queue gets it to themselves until they answer or the offer runs out. Joining never creates a venue
 * reservation or grants venue access.
 */
@Service
public class RosterService {

	static final Duration OFFER_FOR = Duration.ofMinutes(30);

	/** No offers this close to the start: nobody could answer and pay in time. */
	static final Duration LAST_OFFER = Duration.ofMinutes(5);

	private final GameRepository games;

	private final GameParticipantRepository participants;

	private final PlayerOfferRepository offers;

	private final SplitShareRepository shares;

	private final ContributionRepository contributions;

	private final PlayerProfileService profiles;

	private final PlayPlaces places;

	private final PlayNotices notices;

	private final BookingLifecycle lifecycle;

	private final ReservationBalances balances;

	private final Clock clock;

	RosterService(GameRepository games, GameParticipantRepository participants, PlayerOfferRepository offers,
			SplitShareRepository shares, ContributionRepository contributions, PlayerProfileService profiles,
			PlayPlaces places, PlayNotices notices, BookingLifecycle lifecycle, ReservationBalances balances,
			Clock clock) {
		this.games = games;
		this.participants = participants;
		this.offers = offers;
		this.shares = shares;
		this.contributions = contributions;
		this.profiles = profiles;
		this.places = places;
		this.notices = notices;
		this.lifecycle = lifecycle;
		this.balances = balances;
		this.clock = clock;
	}

	// ----- Players

	/**
	 * Asks for a place. With open joining the player gets a free place at once or joins the queue; with approval
	 * the organizer decides. Someone who left can ask again and goes to the back.
	 */
	@Transactional
	public void join(UUID gameId) {
		PlayerProfile me = profiles.require();
		Game game = lock(gameId);
		if (game.getOrganizerId().equals(me.getId())) {
			throw ApiException.conflict("organizer", "You organize this game.");
		}
		if (game.getState() != Game.State.OPEN) {
			throw ApiException.conflict("game_not_open", "This game is not taking players now.");
		}
		PlayPlaces.Place place = places.of(game);
		Instant now = clock.instant();
		if (!place.startsAt().isAfter(now)) {
			throw ApiException.conflict("game_started", "This game has already started.");
		}
		GameParticipant p = participants.findByGameIdAndPlayerId(game.getId(), me.getId()).orElse(null);
		if (p != null && p.active()) {
			throw ApiException.conflict("already_joined", "You are already on this game's list.");
		}
		if (p != null && (p.getState() == State.REMOVED || p.getState() == State.DECLINED)) {
			throw ApiException.conflict("not_accepted", "The organizer did not accept you for this game.");
		}
		if (p == null) {
			p = new GameParticipant(game.getBusinessId(), game.getId(), me.getId());
		}
		State next = game.getJoining() == Game.Joining.APPROVAL ? State.REQUESTED
				: hasFreePlace(game) ? State.JOINED : State.WAITING;
		p.request(next, game.getShare(), now);
		participants.saveAndFlush(p);
		if (next == State.JOINED) {
			addShares(game, p, me);
		}
	}

	/** Leaves the game or its queue. Open shares close; money already paid can be asked back. */
	@Transactional
	public void leave(UUID gameId, String reason) {
		PlayerProfile me = profiles.require();
		Game game = lock(gameId);
		GameParticipant p = participants.findByGameIdAndPlayerId(game.getId(), me.getId())
			.filter(GameParticipant::active)
			.orElseThrow(() -> ApiException.conflict("not_in_game", "You are not on this game's list."));
		Instant now = clock.instant();
		exit(p, State.LEFT, text(reason, "Left the game"), now);
		fill(game, now);
	}

	/** Takes the offered place; returns the game's id. */
	@Transactional
	public UUID acceptOffer(UUID offerId) {
		Answer a = answer(offerId);
		a.offer().answer(PlayerOffer.State.ACCEPTED, a.now());
		a.participant().join(a.now());
		participants.flush();
		addShares(a.game(), a.participant(), a.me());
		return a.game().getId();
	}

	/** Turns the place down; it passes to the next player. Returns the game's id. */
	@Transactional
	public UUID declineOffer(UUID offerId) {
		Answer a = answer(offerId);
		a.offer().answer(PlayerOffer.State.DECLINED, a.now());
		exit(a.participant(), State.LEFT, "Declined the offered place", a.now());
		fill(a.game(), a.now());
		return a.game().getId();
	}

	// ----- The organizer

	/** Accepts a request: a free place if there is one, otherwise the front of what the queue allows. */
	@Transactional
	public void approve(UUID gameId, UUID participantId) {
		Organized o = organized(gameId, participantId);
		GameParticipant p = o.participant();
		if (p.getState() != State.REQUESTED) {
			throw ApiException.conflict("invalid_state", "Only a request can be accepted.");
		}
		if (hasFreePlace(o.game())) {
			p.join(clock.instant());
			participants.flush();
			addShares(o.game(), p, profiles.get(p.getPlayerId()));
			notices.tell(o.game(), places.of(o.game()), p, "play.joined", Map.of());
		}
		else {
			p.queue();
		}
	}

	@Transactional
	public void decline(UUID gameId, UUID participantId, String reason) {
		Organized o = organized(gameId, participantId);
		State s = o.participant().getState();
		if (s != State.REQUESTED && s != State.WAITING) {
			throw ApiException.conflict("invalid_state", "Only a request or a player in the queue can be declined.");
		}
		exit(o.participant(), State.DECLINED, text(reason, "Not accepted by the organizer"), clock.instant());
	}

	/** Removes a player; the reason is kept and the place passes to the queue. */
	@Transactional
	public void remove(UUID gameId, UUID participantId, String reason) {
		if (reason == null || reason.isBlank()) {
			throw ApiException.invalidField("reason", "Say why the player is removed.");
		}
		Organized o = organized(gameId, participantId);
		if (!o.participant().active()) {
			throw ApiException.conflict("invalid_state", "This player is no longer on the list.");
		}
		Instant now = clock.instant();
		exit(o.participant(), State.REMOVED, reason.strip(), now);
		fill(o.game(), now);
	}

	/** The organizer handles check-in at the game and marks who came. */
	@Transactional
	public void attendance(UUID gameId, UUID participantId, boolean attended) {
		Organized o = organized(gameId, participantId);
		if (o.participant().getState() != State.JOINED) {
			throw ApiException.conflict("invalid_state", "Only players with a place can be marked.");
		}
		o.participant().attended(attended);
	}

	// ----- Offers running out

	@Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT19S")
	public void run() {
		expireOffers();
	}

	/** Offers past their time lapse; each place passes to the next player in the queue. */
	@Transactional
	public int expireOffers() {
		Instant now = clock.instant();
		int expired = 0;
		for (UUID id : offers.findDue(now)) {
			Game game = lock(participants.findGameIdByOfferId(id).orElseThrow());
			PlayerOffer offer = offers.lockById(id).orElseThrow();
			if (offer.getState() != PlayerOffer.State.LIVE) {
				continue;
			}
			offer.answer(PlayerOffer.State.EXPIRED, now);
			GameParticipant p = participants.lockById(offer.getParticipantId()).orElseThrow();
			exit(p, State.LAPSED, "The offer ran out", now);
			fill(game, now);
			expired++;
		}
		return expired;
	}

	// ----- Shared with the game's other services

	/** Offers free places to the queue, first come first served, while the game is open. */
	void fill(Game game, Instant now) {
		if (game.getState() != Game.State.OPEN) {
			return;
		}
		PlayPlaces.Place place = places.of(game);
		if (place == null || !place.startsAt().minus(LAST_OFFER).isAfter(now)) {
			return;
		}
		long free = game.getLimit() - participants.countByGameIdAndStateIn(game.getId(), GameParticipant.HOLDS_PLACE);
		if (free <= 0) {
			return;
		}
		List<GameParticipant> queue = participants.findByGameIdAndStateInOrderByRequestedAt(game.getId(),
				EnumSet.of(State.WAITING));
		Instant expires = now.plus(OFFER_FOR).isBefore(place.startsAt()) ? now.plus(OFFER_FOR) : place.startsAt();
		for (GameParticipant p : queue.subList(0, (int) Math.min(free, queue.size()))) {
			p.offered();
			PlayerOffer offer = offers.save(new PlayerOffer(game.getBusinessId(), p.getId(), now, expires));
			notices.tell(game, place, p, "play.offered",
					Map.of("offerId", offer.getId().toString(), "expiresAt", expires.toString()));
		}
		participants.flush();
	}

	/** Takes a player off the list: a live offer is withdrawn and shares nobody has paid close. */
	void exit(GameParticipant p, State how, String reason, Instant now) {
		offers.findLive(p.getId()).ifPresent(o -> o.answer(PlayerOffer.State.WITHDRAWN, now));
		p.exit(how, reason, now);
		closeOpenShares(List.of(p.getId()));
	}

	/** Cancels open shares without a payment waiting for review. */
	void closeOpenShares(List<UUID> participantIds) {
		shares.findByParticipantIdInOrderByCreatedAt(participantIds)
			.stream()
			.filter(s -> s.getState() == SplitShare.State.OPEN)
			.filter(s -> !contributions.existsByShareIdAndState(s.getId(), Contribution.State.SUBMITTED))
			.forEach(SplitShare::cancel);
	}

	Game lock(UUID gameId) {
		return games.lockById(gameId).orElseThrow(() -> ApiException.notFound("Game"));
	}

	/** The game, locked, if the signed-in person organizes it. */
	Game organizerLock(UUID gameId) {
		PlayerProfile me = profiles.require();
		Game game = lock(gameId);
		if (!game.getOrganizerId().equals(me.getId())) {
			throw ApiException.forbidden("Only the organizer can do this.");
		}
		return game;
	}

	// ----- Helpers

	private boolean hasFreePlace(Game game) {
		return participants.countByGameIdAndStateIn(game.getId(), GameParticipant.HOLDS_PLACE) < game.getLimit()
				&& participants.countByGameIdAndStateIn(game.getId(), EnumSet.of(State.WAITING)) == 0;
	}

	/**
	 * A player's share of the game's price. To the venue only up to what the booking still needs, counting other
	 * open venue shares; the rest is owed to the organizer, so verified funds never exceed the amount due.
	 */
	private void addShares(Game game, GameParticipant p, PlayerProfile player) {
		long amount = p.getShareDue();
		if (amount <= 0) {
			return;
		}
		BookingRef ref = lifecycle.lock(game.getReservationId());
		long toVenue = 0;
		if (game.getRecipient() == SplitShare.Recipient.VENUE) {
			long due = balances.of(ref.id(), ref.total()).balance();
			long asked = shares.findByReservationIdAndStateIn(ref.id(), EnumSet.of(SplitShare.State.OPEN))
				.stream()
				.filter(s -> s.getRecipient() == SplitShare.Recipient.VENUE)
				.mapToLong(SplitShare::getAmountDue)
				.sum();
			toVenue = Math.max(0, Math.min(amount, due - asked));
		}
		Instant expires = ref.endsAt().plus(Duration.ofDays(30));
		if (toVenue > 0) {
			shares.save(SplitShare.forParticipant(game.getBusinessId(), ref.id(), p.getId(), player.getDisplayName(),
					toVenue, SplitShare.Recipient.VENUE, Tokens.digest(Tokens.newToken()), expires));
		}
		if (amount - toVenue > 0) {
			shares.save(SplitShare.forParticipant(game.getBusinessId(), ref.id(), p.getId(), player.getDisplayName(),
					amount - toVenue, SplitShare.Recipient.ORGANIZER, Tokens.digest(Tokens.newToken()), expires));
		}
	}

	private Answer answer(UUID offerId) {
		PlayerProfile me = profiles.require();
		UUID gameId = participants.findGameIdByOfferId(offerId).orElseThrow(() -> ApiException.notFound("Offer"));
		Game game = lock(gameId);
		PlayerOffer offer = offers.lockById(offerId).orElseThrow();
		GameParticipant p = participants.lockById(offer.getParticipantId()).orElseThrow();
		if (!p.getPlayerId().equals(me.getId())) {
			throw ApiException.notFound("Offer");
		}
		Instant now = clock.instant();
		if (offer.getState() != PlayerOffer.State.LIVE || !offer.getExpiresAt().isAfter(now)) {
			throw ApiException.conflict("offer_closed", "This offer is no longer open.");
		}
		return new Answer(game, p, offer, me, now);
	}

	private Organized organized(UUID gameId, UUID participantId) {
		Game game = organizerLock(gameId);
		GameParticipant p = participants.lockById(participantId)
			.filter(x -> x.getGameId().equals(game.getId()))
			.orElseThrow(() -> ApiException.notFound("Player"));
		return new Organized(game, p);
	}

	private static String text(String value, String fallback) {
		if (value == null || value.isBlank()) {
			return fallback;
		}
		String v = value.strip();
		if (v.length() > 500) {
			throw ApiException.invalidField("reason", "Keep the reason under 500 characters.");
		}
		return v;
	}

	private record Answer(Game game, GameParticipant participant, PlayerOffer offer, PlayerProfile me, Instant now) {
	}

	private record Organized(Game game, GameParticipant participant) {
	}

}
