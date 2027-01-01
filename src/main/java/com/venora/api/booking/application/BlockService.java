package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.AccessContext;
import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.booking.domain.Allocation;
import com.venora.api.booking.domain.AllocationRepository;
import com.venora.api.booking.domain.BlockedSchedule;
import com.venora.api.booking.domain.BlockedScheduleRepository;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.ReservationRepository;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.platform.application.Outbox;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.AdvisoryLocks;
import com.venora.api.venue.application.SpaceService;
import com.venora.api.venue.application.SpaceService.SpaceView;

/**
 * Maintenance and other closures. A block reserves every section of the chosen spaces through the same allocations
 * as bookings, so it can never displace a booking: an overlap is refused and listed.
 */
@Service
public class BlockService {

	private final BlockedScheduleRepository blocks;

	private final AllocationRepository allocations;

	private final ReservationRepository reservations;

	private final SpaceService spaces;

	private final BranchService branches;

	private final BusinessAccess access;

	private final HoldExpiry expiry;

	private final AdvisoryLocks locks;

	private final ActivityRecorder activity;

	private final Outbox outbox;

	private final Clock clock;

	BlockService(BlockedScheduleRepository blocks, AllocationRepository allocations, ReservationRepository reservations,
			SpaceService spaces, BranchService branches, BusinessAccess access, HoldExpiry expiry, AdvisoryLocks locks,
			ActivityRecorder activity, Outbox outbox, Clock clock) {
		this.blocks = blocks;
		this.allocations = allocations;
		this.reservations = reservations;
		this.spaces = spaces;
		this.branches = branches;
		this.access = access;
		this.expiry = expiry;
		this.locks = locks;
		this.activity = activity;
		this.outbox = outbox;
		this.clock = clock;
	}

	@Transactional
	public BlockView create(UUID businessId, BlockInput in) {
		AccessContext ctx = access.require(businessId, Permissions.VENUE_MANAGE, in.branchId());
		BranchView branch = branches.get(businessId, in.branchId());
		if (in.reason() == null || in.reason().isBlank()) {
			throw ApiException.invalidField("reason", "Say why the time is blocked.");
		}
		if (in.spaceIds() == null || in.spaceIds().isEmpty()) {
			throw ApiException.invalidField("spaceIds", "Choose at least one space.");
		}
		ZoneId zone = branch.zone();
		Instant start = in.startsAt().atZone(zone).toInstant();
		Instant end = in.endsAt().atZone(zone).toInstant();
		if (!end.isAfter(start)) {
			throw ApiException.invalidField("endsAt", "The end must be after the start.");
		}
		TreeSet<UUID> resources = new TreeSet<>();
		for (UUID spaceId : in.spaceIds()) {
			SpaceView space = spaces.find(spaceId);
			if (!space.businessId().equals(businessId) || !space.branchId().equals(in.branchId())) {
				throw ApiException.invalidField("spaceIds", "Choose spaces in this branch.");
			}
			resources.addAll(space.resourceIds());
		}
		resources.forEach(id -> locks.lock("resource", id));
		expiry.releaseLapsed(resources, start, end);
		List<Allocation> busy = allocations.findBusy(resources, start, end, clock.instant());
		if (!busy.isEmpty()) {
			List<String> refs = reservations
				.findByIdIn(busy.stream().map(Allocation::getReservationId).filter(Objects::nonNull).distinct().toList())
				.stream()
				.map(Reservation::getReference)
				.sorted()
				.toList();
			throw new ApiException(HttpStatus.CONFLICT, "block_conflict",
					"Bookings or other closures already use this time. Move them first.",
					Map.of("references", refs));
		}
		BlockedSchedule block = blocks.save(new BlockedSchedule(businessId, in.branchId(), ctx.memberId(), in.reason(),
				start, end));
		List<Allocation> claimed = new ArrayList<>();
		resources.forEach(id -> claimed.add(Allocation.forBlock(block, id)));
		allocations.saveAllAndFlush(claimed);
		Map<String, Object> after = new LinkedHashMap<>();
		after.put("startsAt", start.toString());
		after.put("endsAt", end.toString());
		after.put("spaceIds", in.spaceIds().stream().map(UUID::toString).toList());
		activity.record(businessId, "block.created", "blocked_schedule", block.getId(), null, after, in.reason());
		outbox.add(businessId, "block.created",
				Map.of("blockId", block.getId().toString(), "branchId", block.getBranchId().toString()));
		return view(block, zone, in.spaceIds());
	}

	@Transactional
	public BlockView cancel(UUID businessId, UUID blockId, String reason) {
		BlockedSchedule block = blocks.findByIdAndBusinessId(blockId, businessId)
			.orElseThrow(() -> ApiException.notFound("Closure"));
		access.require(businessId, Permissions.VENUE_MANAGE, block.getBranchId());
		Instant now = clock.instant();
		block.cancel(now);
		allocations.findByBlockIdAndReleasedAtIsNull(blockId).forEach(a -> a.release(now));
		activity.record(businessId, "block.canceled", "blocked_schedule", blockId, null, null, reason);
		outbox.add(businessId, "block.canceled",
				Map.of("blockId", blockId.toString(), "branchId", block.getBranchId().toString()));
		return view(block, branches.get(businessId, block.getBranchId()).zone(), List.of());
	}

	@Transactional(readOnly = true)
	public List<BlockView> list(UUID businessId, UUID branchId, Instant from, Instant to) {
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, branchId);
		ZoneId zone = branches.get(businessId, branchId).zone();
		return blocks.findInRange(businessId, List.of(branchId), from, to)
			.stream()
			.map(b -> view(b, zone, List.of()))
			.toList();
	}

	private static BlockView view(BlockedSchedule b, ZoneId zone, List<UUID> spaceIds) {
		return new BlockView(b.getId(), b.getBranchId(), b.getReason(), b.getStartsAt(), b.getEndsAt(),
				b.getStartsAt().atZone(zone).toLocalDateTime(), b.getEndsAt().atZone(zone).toLocalDateTime(),
				b.getState().name().toLowerCase(), spaceIds);
	}

	/** Local date-times in the branch time zone. */
	public record BlockInput(UUID branchId, List<UUID> spaceIds, LocalDateTime startsAt, LocalDateTime endsAt,
			String reason) {
	}

	public record BlockView(UUID id, UUID branchId, String reason, Instant startsAt, Instant endsAt,
			LocalDateTime localStart, LocalDateTime localEnd, String state, List<UUID> spaceIds) {
	}

}
