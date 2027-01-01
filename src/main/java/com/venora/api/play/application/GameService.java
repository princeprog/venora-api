package com.venora.api.play.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.booking.application.BookingLifecycle.BookingRef;
import com.venora.api.booking.application.ReservationBalances;
import com.venora.api.play.domain.Contribution;
import com.venora.api.play.domain.ContributionRepository;
import com.venora.api.play.domain.ContributionReturn;
import com.venora.api.play.domain.ContributionReturnRepository;
import com.venora.api.play.domain.Game;
import com.venora.api.play.domain.GameParticipant;
import com.venora.api.play.domain.GameParticipantRepository;
import com.venora.api.play.domain.GameRepository;
import com.venora.api.play.domain.PlayerOffer;
import com.venora.api.play.domain.PlayerOfferRepository;
import com.venora.api.play.domain.PlayerProfile;
import com.venora.api.play.domain.SplitShare;
import com.venora.api.play.domain.SplitShareRepository;
import com.venora.api.shared.error.ApiException;

/**
 * Public games on bookings. The organizer opens a game from their booking's private link; it stays a private draft
 * until the venue has confirmed the booking, then opens for sign-ups. One booking has at most one live game, and a
 * game never makes another reservation. Anyone can browse open games; the roster, attendance instructions and
 * money are shown only to the organizer and, for their own part, to each player.
 */
@Service
public class GameService {

	static final Set<String> LEVELS = Set.of("all", "beginner", "intermediate", "advanced");

	/** A game can be set up while the booking waits for the venue; it opens once the booking is confirmed. */
	private static final Set<String> CREATABLE = Set.of("held", "under_review", "confirmed");

	private static final int MAX_LISTED = 100;

	/** No end to the discovery range when no day is asked for. */
	private static final Instant FOREVER = Instant.parse("9999-01-01T00:00:00Z");

	private final GameRepository games;

	private final GameParticipantRepository participants;

	private final PlayerOfferRepository offers;

	private final SplitShareRepository shares;

	private final ContributionRepository contributions;

	private final ContributionReturnRepository returns;

	private final PlayerProfileService profiles;

	private final RosterService roster;

	private final ContributionReturnService returnService;

	private final PlayPlaces places;

	private final PlayNotices notices;

	private final BookingLifecycle lifecycle;

	private final ReservationBalances balances;

	private final Clock clock;

	GameService(GameRepository games, GameParticipantRepository participants, PlayerOfferRepository offers,
			SplitShareRepository shares, ContributionRepository contributions, ContributionReturnRepository returns,
			PlayerProfileService profiles, RosterService roster, ContributionReturnService returnService,
			PlayPlaces places, PlayNotices notices, BookingLifecycle lifecycle, ReservationBalances balances,
			Clock clock) {
		this.games = games;
		this.participants = participants;
		this.offers = offers;
		this.shares = shares;
		this.contributions = contributions;
		this.returns = returns;
		this.profiles = profiles;
		this.roster = roster;
		this.returnService = returnService;
		this.places = places;
		this.notices = notices;
		this.lifecycle = lifecycle;
		this.balances = balances;
		this.clock = clock;
	}

	// ----- The organizer

	/**
	 * Sets up a game on the booking behind {@code bookingToken}. A confirmed booking opens it at once; otherwise it
	 * stays a draft until the organizer publishes it after the venue confirms.
	 */
	@Transactional
	public GameView create(GameInput in) {
		PlayerProfile me = profiles.require();
		if (in.bookingToken() == null || in.bookingToken().isBlank()) {
			throw ApiException.invalidField("bookingToken", "Start the game from your booking's link.");
		}
		BookingRef ref = lifecycle.lockForLink(in.bookingToken());
		if (!CREATABLE.contains(ref.state())) {
			throw ApiException.conflict("invalid_state",
					"A game needs an upcoming booking that is held, under review or confirmed.");
		}
		Instant now = clock.instant();
		if (!ref.startsAt().isAfter(now)) {
			throw ApiException.conflict("game_started", "This booking has already started.");
		}
		if (games.findLive(ref.id()).isPresent()) {
			throw ApiException.conflict("game_exists", "This booking already has a game.");
		}
		SplitShare.Recipient recipient = SplitShare.Recipient.of(in.recipient());
		if (recipient == null) {
			throw ApiException.invalidField("recipient", "Choose who collects the shares: venue or organizer.");
		}
		Game game = new Game(ref.businessId(), ref.id(), me.getId(), recipient, ref.startsAt());
		describe(game, in, ref, 0);
		games.saveAndFlush(game);
		if ("confirmed".equals(ref.state())) {
			game.publish(now);
		}
		return view(game, me);
	}

	/**
	 * Changes the game's details. The limit never drops below the places taken, and a higher one offers the new
	 * places to the queue. A new share applies to players who ask from now on; those already listed keep theirs.
	 */
	@Transactional
	public GameView update(UUID gameId, GameInput in) {
		Game game = roster.organizerLock(gameId);
		if (!game.live()) {
			throw ApiException.conflict("invalid_state", "This game is " + game.getState().value() + ".");
		}
		BookingRef ref = lifecycle.refs(List.of(game.getReservationId())).get(game.getReservationId());
		long taken = participants.countByGameIdAndStateIn(game.getId(), GameParticipant.HOLDS_PLACE);
		describe(game, in, ref, taken);
		games.flush();
		roster.fill(game, clock.instant());
		return view(game, profiles.require());
	}

	/** Opens a draft or paused game for sign-ups. The booking must be confirmed and still ahead. */
	@Transactional
	public GameView publish(UUID gameId) {
		Game game = roster.organizerLock(gameId);
		BookingRef ref = lifecycle.refs(List.of(game.getReservationId())).get(game.getReservationId());
		if (!"confirmed".equals(ref.state())) {
			throw ApiException.conflict("booking_not_confirmed",
					"The venue has not confirmed the booking yet. The game stays private until it does.");
		}
		Instant now = clock.instant();
		if (!ref.startsAt().isAfter(now)) {
			throw ApiException.conflict("game_started", "This booking has already started.");
		}
		game.publish(now);
		roster.fill(game, now);
		return view(game, profiles.require());
	}

	/** Stops sign-ups for a while; the roster and queue stay. */
	@Transactional
	public GameView pause(UUID gameId, String reason) {
		Game game = roster.organizerLock(gameId);
		if (game.getState() != Game.State.OPEN) {
			throw ApiException.conflict("invalid_state", "Only an open game can be paused.");
		}
		game.pause(reason == null || reason.isBlank() ? "Paused by the organizer" : limit(reason, "reason"));
		return view(game, profiles.require());
	}

	/** No more sign-ups, for a full game or one that has been played. */
	@Transactional
	public GameView close(UUID gameId) {
		Game game = roster.organizerLock(gameId);
		game.close();
		return view(game, profiles.require());
	}

	/**
	 * Cancels the game, not the booking: the court stays booked under the venue's rules. Players are told, open
	 * shares close, and money paid to the organizer is put up for return.
	 */
	@Transactional
	public GameView cancel(UUID gameId, String reason) {
		if (reason == null || reason.isBlank()) {
			throw ApiException.invalidField("reason", "Say why the game is canceled.");
		}
		Game game = roster.organizerLock(gameId);
		canceled(game, limit(reason, "reason"), false);
		return view(game, profiles.require());
	}

	// ----- The venue changed the booking (from the outbox, must not throw)

	/**
	 * The venue moved the booking: the game follows its new start, and sign-ups pause until the organizer confirms
	 * the new time works.
	 */
	void bookingMoved(UUID reservationId) {
		games.findLive(reservationId).ifPresent(found -> {
			Game game = games.lockById(found.getId()).orElseThrow();
			BookingRef moved = lifecycle.refs(List.of(reservationId)).get(reservationId);
			if (moved != null) {
				game.bookingStartsAt(moved.startsAt());
			}
			if (game.getState() != Game.State.OPEN) {
				return;
			}
			game.pause("The venue changed the time. The organizer will confirm it before sign-ups open again.");
			notices.tell(game, places.of(game), active(game), "play.paused", Map.of("reason", game.getStateReason()));
		});
	}

	/** The booking was canceled or expired: so is the game, and every payer's money is put up for return. */
	void bookingGone(UUID reservationId, String reason) {
		games.findLive(reservationId).ifPresent(found -> {
			canceled(games.lockById(found.getId()).orElseThrow(), reason, true);
		});
	}

	private void canceled(Game game, String reason, boolean bookingGone) {
		Instant now = clock.instant();
		game.cancel(reason);
		List<GameParticipant> all = participants.findByGameIdOrderByRequestedAt(game.getId());
		List<GameParticipant> active = all.stream().filter(GameParticipant::active).toList();
		offers.findLive(all.stream().map(GameParticipant::getId).toList())
			.forEach(o -> o.answer(PlayerOffer.State.WITHDRAWN, now));
		roster.closeOpenShares(all.stream().map(GameParticipant::getId).toList());
		notices.tell(game, places.of(game), active, "play.canceled", Map.of("reason", reason));
		returnService.openForCanceledGame(game, all, reason, bookingGone);
	}

	// ----- Reading

	/** Open games with places to browse, soonest first. No booking link and no venue customer details. */
	@Transactional(readOnly = true)
	public List<GameCard> discover(String sport, LocalDate date) {
		Instant now = clock.instant();
		Instant from = now;
		Instant to = FOREVER;
		if (date != null) {
			// Every time zone's calendar day falls in this range; the day at the venue is checked below.
			from = latest(now, date.atStartOfDay(ZoneOffset.MAX).toInstant());
			to = date.plusDays(1).atStartOfDay(ZoneOffset.MIN).toInstant();
			if (!to.isAfter(from)) {
				return List.of();
			}
		}
		String key = sport == null ? "" : sport.strip().toLowerCase(Locale.ROOT);
		List<Game> open = games.findOpen(from, to, key, Limit.of(date == null ? MAX_LISTED : MAX_LISTED * 2));
		Map<UUID, PlayPlaces.Place> where = places.of(open);
		List<Game> listed = open.stream()
			.filter(g -> where.containsKey(g.getId()))
			.filter(g -> where.get(g.getId()).startsAt().isAfter(now))
			.filter(g -> date == null || where.get(g.getId()).date().equals(date))
			.limit(MAX_LISTED)
			.toList();
		return cards(listed, where, Map.of());
	}

	private static Instant latest(Instant a, Instant b) {
		return a.isAfter(b) ? a : b;
	}

	/** The games the signed-in person organizes or has asked to play in, soonest first. */
	@Transactional(readOnly = true)
	public MyGames mine() {
		Optional<PlayerProfile> me = profiles.current();
		if (me.isEmpty()) {
			return new MyGames(false, List.of(), List.of());
		}
		List<Game> organizing = games.findByOrganizerIdOrderByCreatedAtDesc(me.get().getId());
		List<GameParticipant> mine = participants.findByPlayerIdOrderByRequestedAtDesc(me.get().getId());
		List<Game> playing = games.findByIdIn(mine.stream().map(GameParticipant::getGameId).toList());
		Map<UUID, String> myStates = mine.stream()
			.collect(Collectors.toMap(GameParticipant::getGameId, p -> p.getState().value()));
		List<Game> every = new ArrayList<>(organizing);
		every.addAll(playing);
		Map<UUID, PlayPlaces.Place> where = places.of(every);
		Comparator<Game> soonest = Comparator.comparing(g -> where.get(g.getId()).startsAt());
		return new MyGames(true,
				cards(organizing.stream().filter(g -> where.containsKey(g.getId())).sorted(soonest).toList(), where,
						Map.of()),
				cards(playing.stream().filter(g -> where.containsKey(g.getId())).sorted(soonest).toList(), where,
						myStates));
	}

	/** One game. A signed-in player sees their own part; the organizer sees the roster and the money. */
	@Transactional(readOnly = true)
	public GameView view(UUID gameId) {
		Game game = games.findById(gameId).orElseThrow(() -> ApiException.notFound("Game"));
		PlayerProfile me = profiles.current().orElse(null);
		boolean organizer = me != null && game.getOrganizerId().equals(me.getId());
		if (game.getState() == Game.State.DRAFT && !organizer) {
			throw ApiException.notFound("Game");
		}
		return view(game, me);
	}

	private GameView view(Game game, PlayerProfile me) {
		PlayPlaces.Place place = places.of(game);
		boolean isOrganizer = me != null && game.getOrganizerId().equals(me.getId());
		List<GameParticipant> all = participants.findByGameIdOrderByRequestedAt(game.getId());
		long taken = all.stream().filter(p -> GameParticipant.HOLDS_PLACE.contains(p.getState())).count();
		long waiting = all.stream().filter(p -> p.getState() == GameParticipant.State.WAITING).count();
		Set<UUID> shown = all.stream()
			.filter(p -> isOrganizer || p.getState() == GameParticipant.State.JOINED)
			.map(GameParticipant::getPlayerId)
			.collect(Collectors.toCollection(java.util.HashSet::new));
		shown.add(game.getOrganizerId());
		Map<UUID, PlayerProfile> people = profiles.byIds(shown);
		Optional<GameParticipant> mine = me == null ? Optional.empty()
				: all.stream().filter(p -> p.getPlayerId().equals(me.getId())).findFirst();
		List<UUID> seenParticipants = isOrganizer ? all.stream().map(GameParticipant::getId).toList()
				: mine.map(p -> List.of(p.getId())).orElse(List.of());
		Money money = money(seenParticipants, place);
		List<String> players = all.stream()
			.filter(p -> p.getState() == GameParticipant.State.JOINED)
			.map(p -> people.get(p.getPlayerId()).getDisplayName())
			.toList();
		Map<UUID, PlayerOffer> liveOffers = offers.findLive(seenParticipants)
			.stream()
			.collect(Collectors.toMap(PlayerOffer::getParticipantId, Function.identity()));

		MeView meView = mine.map(p -> {
			boolean joined = p.getState() == GameParticipant.State.JOINED;
			boolean out = !p.active() || game.getState() == Game.State.CANCELED;
			return new MeView(p.getId(), p.getState().value(), p.getExitReason(),
					offerView(liveOffers.get(p.getId())), joined ? game.getAttendance() : null,
					joined ? players : List.of(), money.shares(p.getId(), place, true), out);
		}).orElse(null);

		OrganizerView organizerView = null;
		if (isOrganizer) {
			BookingRef ref = place.booking();
			var balance = balances.of(ref.id(), ref.total());
			List<RosterEntry> entries = all.stream().map(p -> {
				PlayerProfile who = people.get(p.getPlayerId());
				return new RosterEntry(p.getId(), who.getDisplayName(), who.getSkill(), p.getState().value(),
						p.getRequestedAt(), p.getJoinedAt(), p.getAttended(), p.getExitReason(),
						offerView(liveOffers.get(p.getId())), money.shares(p.getId(), place, false));
			}).toList();
			organizerView = new OrganizerView(ref.reference(), ref.state(), ref.total(), balance.paid(),
					balance.balance(), money.receivedByOrganizer(), money.owedToOrganizer(), game.getAttendance(),
					entries);
		}

		return new GameView(game.getId(), game.getState().value(), game.getStateReason(), game.getSport(),
				game.getLevel(), game.getLimit(), Math.max(0, game.getLimit() - taken), waiting,
				game.getJoining().value(), game.getTerms(), game.getShare(), game.getRecipient().value(), venue(place),
				place.date(), place.start(), place.end(), place.startsAt(),
				people.get(game.getOrganizerId()).getDisplayName(), me != null, isOrganizer, meView, organizerView);
	}

	// ----- Helpers

	private List<GameParticipant> active(Game game) {
		return participants.findByGameIdOrderByRequestedAt(game.getId())
			.stream()
			.filter(GameParticipant::active)
			.toList();
	}

	private void describe(Game game, GameInput in, BookingRef ref, long taken) {
		String sport = in.sport() == null ? "" : in.sport().strip();
		if (sport.isEmpty() || sport.length() > 40) {
			throw ApiException.invalidField("sport", "Name the sport (up to 40 characters).");
		}
		if (in.level() == null || !LEVELS.contains(in.level())) {
			throw ApiException.invalidField("level", "Choose all, beginner, intermediate or advanced.");
		}
		if (in.limit() == null || in.limit() < 1 || in.limit() > 100) {
			throw ApiException.invalidField("limit", "Allow between 1 and 100 players.");
		}
		if (in.limit() < taken) {
			throw ApiException.invalidField("limit", taken + " places are already taken. Remove players first.");
		}
		Game.Joining joining = Game.Joining.of(in.joining());
		if (joining == null) {
			throw ApiException.invalidField("joining", "Choose open or approval.");
		}
		String terms = optional(in.terms(), 2000, "terms");
		String attendance = optional(in.attendance(), 1000, "attendance");
		if (in.share() == null || in.share() < 0) {
			throw ApiException.invalidField("share", "Enter each player's share, or zero.");
		}
		if (in.share() * in.limit() > ref.total()) {
			throw ApiException.invalidField("share", "A share for every place adds up to more than the booking's price.");
		}
		game.describe(sport, in.level(), in.limit(), joining, terms, attendance, in.share());
	}

	private List<GameCard> cards(List<Game> list, Map<UUID, PlayPlaces.Place> where, Map<UUID, String> myStates) {
		if (list.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = list.stream().map(Game::getId).toList();
		Map<UUID, Long> taken = counts(ids, GameParticipant.HOLDS_PLACE);
		Map<UUID, Long> waiting = counts(ids, EnumSet.of(GameParticipant.State.WAITING));
		Map<UUID, PlayerProfile> organizers = profiles.byIds(list.stream().map(Game::getOrganizerId).toList());
		return list.stream().map(g -> {
			PlayPlaces.Place p = where.get(g.getId());
			return new GameCard(g.getId(), g.getState().value(), g.getSport(), g.getLevel(), venue(p), p.date(),
					p.start(), p.end(), p.startsAt(), g.getLimit(),
					Math.max(0, g.getLimit() - taken.getOrDefault(g.getId(), 0L)), waiting.getOrDefault(g.getId(), 0L),
					g.getShare(), g.getRecipient().value(), g.getJoining().value(),
					organizers.get(g.getOrganizerId()).getDisplayName(), myStates.get(g.getId()));
		}).toList();
	}

	private Map<UUID, Long> counts(Collection<UUID> gameIds, Collection<GameParticipant.State> states) {
		return participants.countPlaces(gameIds, states)
			.stream()
			.collect(Collectors.toMap(GameParticipantRepository.PlaceCount::getGameId,
					GameParticipantRepository.PlaceCount::getPlaces));
	}

	private Money money(List<UUID> participantIds, PlayPlaces.Place place) {
		List<SplitShare> list = participantIds.isEmpty() ? List.of()
				: shares.findByParticipantIdInOrderByCreatedAt(participantIds);
		List<Contribution> paid = list.isEmpty() ? List.of()
				: contributions.findByShareIdInOrderByCreatedAt(list.stream().map(SplitShare::getId).toList());
		Map<UUID, ContributionReturn> latestReturn = returns
			.findByContributionIdInOrderByCreatedAt(paid.stream().map(Contribution::getId).toList())
			.stream()
			.collect(Collectors.toMap(ContributionReturn::getContributionId, Function.identity(), (a, b) -> b));
		return new Money(list, paid.stream().collect(Collectors.groupingBy(Contribution::getShareId)), latestReturn,
				returnService);
	}

	private static VenueView venue(PlayPlaces.Place p) {
		return new VenueView(p.venueName(), p.slug(), p.branchName(), p.address(), p.timeZone(), p.spaceName());
	}

	private static OfferView offerView(PlayerOffer o) {
		return o == null ? null : new OfferView(o.getId(), o.getExpiresAt());
	}

	private static String optional(String value, int max, String field) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String v = value.strip();
		if (v.length() > max) {
			throw ApiException.invalidField(field, "Keep this under " + max + " characters.");
		}
		return v;
	}

	private static String limit(String value, String field) {
		String v = value.strip();
		if (v.length() > 500) {
			throw ApiException.invalidField(field, "Keep the reason under 500 characters.");
		}
		return v;
	}

	/** Shares, contributions and returns of the participants a viewer may see. */
	private record Money(List<SplitShare> shares, Map<UUID, List<Contribution>> byShare,
			Map<UUID, ContributionReturn> latestReturn, ContributionReturnService returnService) {

		List<ShareView> shares(UUID participantId, PlayPlaces.Place place, boolean forPlayer) {
			return shares.stream().filter(s -> participantId.equals(s.getParticipantId())).map(s -> {
				List<Contribution> paid = byShare.getOrDefault(s.getId(), List.of());
				boolean waiting = paid.stream().anyMatch(c -> c.getState() == Contribution.State.SUBMITTED);
				String notice = !paid.isEmpty() && paid.getLast().getState() == Contribution.State.REJECTED
						? "The last payment could not be confirmed. Check the amount and reference, then send it again."
						: null;
				boolean toVenue = s.getRecipient() == SplitShare.Recipient.VENUE;
				return new ShareView(s.getId(), s.getAmountDue(), s.getRecipient().value(),
						waiting ? "under_review" : s.getState().value(),
						forPlayer && toVenue && s.getState() == SplitShare.State.OPEN ? place.paymentInstructions()
								: null,
						notice,
						paid.stream()
							.map(c -> new ContributionView(c.getId(), c.getAmount(), c.getRecipient().value(),
									c.getState().value(), c.getReference(), c.getCreatedAt(), c.getPaidAt(),
									returnService.view(latestReturn.get(c.getId()))))
							.toList());
			}).toList();
		}

		long receivedByOrganizer() {
			Set<UUID> organizerShares = shares.stream()
				.filter(s -> s.getRecipient() == SplitShare.Recipient.ORGANIZER)
				.map(SplitShare::getId)
				.collect(Collectors.toSet());
			return byShare.entrySet()
				.stream()
				.filter(e -> organizerShares.contains(e.getKey()))
				.flatMap(e -> e.getValue().stream())
				.filter(c -> c.getState() == Contribution.State.CONFIRMED)
				.mapToLong(Contribution::getAmount)
				.sum();
		}

		long owedToOrganizer() {
			return shares.stream()
				.filter(s -> s.getRecipient() == SplitShare.Recipient.ORGANIZER && s.getState() == SplitShare.State.OPEN)
				.mapToLong(SplitShare::getAmountDue)
				.sum();
		}

	}

	/**
	 * {@code level}: all, beginner, intermediate or advanced. {@code joining}: open (first come) or approval.
	 * {@code share}: each player's part in centavos. {@code recipient}: venue or organizer, set once.
	 * {@code attendance} is shown only to accepted players.
	 */
	public record GameInput(String bookingToken, String sport, String level, Integer limit, String joining,
			String terms, String attendance, Long share, String recipient) {
	}

	public record VenueView(String name, String slug, String branchName, String address, String timeZone,
			String spaceName) {
	}

	/** {@code myState} is the viewer's place on the list, in their own list only. */
	public record GameCard(UUID id, String state, String sport, String level, VenueView venue, LocalDate date,
			LocalTime start, LocalTime end, Instant startsAt, int limit, long placesLeft, long waiting, long share,
			String recipient, String joining, String organizerName, String myState) {
	}

	public record MyGames(boolean hasProfile, List<GameCard> organizing, List<GameCard> playing) {
	}

	public record OfferView(UUID id, Instant expiresAt) {
	}

	public record ReturnView(UUID id, long amount, String reason, String status, String note, Instant requestedAt,
			Instant processedAt) {
	}

	public record ContributionView(UUID id, long amount, String recipient, String state, String reference,
			Instant sentAt, Instant paidAt, ReturnView returned) {
	}

	/**
	 * {@code state}: open, under_review, paid or canceled. {@code paymentInstructions}: how to pay the venue, for
	 * the player's own open venue share.
	 */
	public record ShareView(UUID id, long amountDue, String recipient, String state,
			Map<String, Object> paymentInstructions, String notice, List<ContributionView> contributions) {
	}

	/**
	 * The viewer's own part. {@code attendance} and {@code players} only once they have a place; {@code canAskReturn}
	 * once they are off the list or the game is canceled.
	 */
	public record MeView(UUID participantId, String state, String exitReason, OfferView offer, String attendance,
			List<String> players, List<ShareView> shares, boolean canAskReturn) {
	}

	public record RosterEntry(UUID id, String name, String skill, String state, Instant requestedAt,
			Instant joinedAt, Boolean attended, String exitReason, OfferView offer, List<ShareView> shares) {
	}

	/**
	 * For the organizer: the booking's balance with the venue, which only verified venue payments lower, kept apart
	 * from money paid to the organizer and still owed to them.
	 */
	public record OrganizerView(String bookingReference, String bookingState, long total, long paidToVenue,
			long balance, long receivedByOrganizer, long owedToOrganizer, String attendance, List<RosterEntry> roster) {
	}

	public record GameView(UUID id, String state, String stateReason, String sport, String level, int limit,
			long placesLeft, long waiting, String joining, String terms, long share, String recipient, VenueView venue,
			LocalDate date, LocalTime start, LocalTime end, Instant startsAt, String organizerName, boolean hasProfile,
			boolean isOrganizer, MeView me, OrganizerView organizer) {
	}

}
