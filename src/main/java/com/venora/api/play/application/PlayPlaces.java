package com.venora.api.play.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.venora.api.booking.application.BookingLifecycle;
import com.venora.api.booking.application.BookingLifecycle.BookingRef;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BusinessService;
import com.venora.api.play.domain.Game;
import com.venora.api.venue.application.SpaceService;

/**
 * Where and when games are played, read from their bookings: venue, branch, space and the time in the branch's
 * zone. Nothing here comes from the venue's customer records.
 */
@Component
class PlayPlaces {

	private final BookingLifecycle lifecycle;

	private final BusinessService businesses;

	private final BranchService branches;

	private final SpaceService spaces;

	PlayPlaces(BookingLifecycle lifecycle, BusinessService businesses, BranchService branches, SpaceService spaces) {
		this.lifecycle = lifecycle;
		this.businesses = businesses;
		this.branches = branches;
		this.spaces = spaces;
	}

	Place of(Game game) {
		return of(List.of(game)).get(game.getId());
	}

	/**
	 * Places keyed by game id, in the order given. Games whose booking, venue, branch or space is gone are left out.
	 * Bookings, venues, branches and spaces are each read in one query, however many games there are.
	 */
	Map<UUID, Place> of(Collection<Game> games) {
		if (games.isEmpty()) {
			return Map.of();
		}
		Map<UUID, BookingRef> refs = lifecycle.refs(games.stream().map(Game::getReservationId).toList());
		Map<UUID, BusinessService.BusinessView> businessById = businesses
			.getAll(refs.values().stream().map(BookingRef::businessId).collect(Collectors.toSet()));
		Map<UUID, BranchService.BranchView> branchById = branches
			.byIds(refs.values().stream().map(BookingRef::branchId).collect(Collectors.toSet()));
		Map<UUID, SpaceService.SpaceView> spaceById = spaces
			.findAll(refs.values().stream().map(BookingRef::spaceId).collect(Collectors.toSet()));
		Map<UUID, Place> out = new LinkedHashMap<>();
		for (Game g : games) {
			BookingRef ref = refs.get(g.getReservationId());
			if (ref == null) {
				continue;
			}
			var business = businessById.get(ref.businessId());
			var branch = branchById.get(ref.branchId());
			var space = spaceById.get(ref.spaceId());
			if (business == null || branch == null || space == null) {
				continue;
			}
			out.put(g.getId(), new Place(ref, business.name(), business.slug(), business.paymentInstructions(),
					branch.name(), branch.address(), branch.timeZone(), space.name()));
		}
		return out;
	}

	record Place(BookingRef booking, String venueName, String slug, Map<String, Object> paymentInstructions,
			String branchName, String address, String timeZone, String spaceName) {

		ZoneId zone() {
			return ZoneId.of(timeZone);
		}

		Instant startsAt() {
			return booking.startsAt();
		}

		LocalDate date() {
			return booking.startsAt().atZone(zone()).toLocalDate();
		}

		LocalTime start() {
			return booking.startsAt().atZone(zone()).toLocalTime();
		}

		LocalTime end() {
			return booking.endsAt().atZone(zone()).toLocalTime();
		}

	}

}
