package com.venora.api.venue.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.application.BusinessAccess;
import com.venora.api.access.application.Permissions;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.venue.domain.BookingPolicy;
import com.venora.api.venue.domain.BookingPolicy.Rules;
import com.venora.api.venue.domain.BookingPolicyRepository;
import com.venora.api.venue.domain.Space;
import com.venora.api.venue.domain.SpaceRepository;

/** Versioned booking rules per space. A quote snapshots the version it used. */
@Service
public class PolicyService {

	private final BookingPolicyRepository policies;

	private final SpaceRepository spaces;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	PolicyService(BookingPolicyRepository policies, SpaceRepository spaces, BusinessAccess access,
			ActivityRecorder activity) {
		this.policies = policies;
		this.spaces = spaces;
		this.access = access;
		this.activity = activity;
	}

	@Transactional
	public PolicyView addVersion(UUID businessId, UUID spaceId, LocalDate startDate, Rules rules) {
		Space space = spaces.findByIdAndBusinessId(spaceId, businessId).orElseThrow(() -> ApiException.notFound("Space"));
		access.require(businessId, Permissions.VENUE_MANAGE, space.getBranchId());
		validate(rules);
		int version = policies.maxVersion(spaceId) + 1;
		BookingPolicy policy = policies.saveAndFlush(new BookingPolicy(businessId, spaceId, version, startDate, rules));
		activity.record(businessId, "policy.added", "space", spaceId, null,
				Map.of("version", version, "startDate", startDate.toString(), "depositBps", rules.depositBps()), null);
		return PolicyView.of(policy);
	}

	@Transactional(readOnly = true)
	public List<PolicyView> versions(UUID businessId, UUID spaceId) {
		Space space = spaces.findByIdAndBusinessId(spaceId, businessId).orElseThrow(() -> ApiException.notFound("Space"));
		access.requireRead(businessId, Permissions.CALENDAR_VIEW, space.getBranchId());
		return policies.findBySpaceIdOrderByVersionDesc(spaceId).stream().map(PolicyView::of).toList();
	}

	/** The version in force for a space on a local date. */
	@Transactional(readOnly = true)
	public Optional<PolicyView> effective(UUID spaceId, LocalDate date) {
		return policies.findEffective(spaceId, date).map(PolicyView::of);
	}

	@Transactional(readOnly = true)
	public PolicyView get(UUID policyId) {
		return policies.findById(policyId).map(PolicyView::of).orElseThrow(() -> ApiException.notFound("Policy"));
	}

	private static void validate(Rules r) {
		if (r.intervalMin() < 5 || r.intervalMin() > 240) {
			throw ApiException.invalidField("intervalMin", "Use 5 to 240 minutes.");
		}
		if (r.minDurationMin() <= 0 || r.minDurationMin() % r.intervalMin() != 0) {
			throw ApiException.invalidField("minDurationMin", "Use a multiple of the booking interval.");
		}
		if (r.maxDurationMin() < r.minDurationMin() || r.maxDurationMin() % r.intervalMin() != 0) {
			throw ApiException.invalidField("maxDurationMin",
					"Use a multiple of the booking interval, at least the minimum duration.");
		}
		if (r.depositBps() < 0 || r.depositBps() > 10000) {
			throw ApiException.invalidField("depositBps", "Use 0 to 10000 (0% to 100%).");
		}
		if (r.holdMin() < 1 || r.holdMin() > 1440) {
			throw ApiException.invalidField("holdMin", "Use 1 to 1440 minutes.");
		}
		if (r.noticeMin() < 0 || r.bufferMin() < 0 || r.graceMin() < 0 || r.cancelMin() < 0) {
			throw ApiException.invalidField("noticeMin", "Times cannot be negative.");
		}
	}

	public record PolicyView(UUID id, UUID spaceId, int version, LocalDate startDate, int intervalMin,
			int minDurationMin, int maxDurationMin, int noticeMin, int bufferMin, int holdMin, int graceMin,
			int depositBps, int cancelMin, Map<String, Object> terms) {

		static PolicyView of(BookingPolicy p) {
			Rules r = p.rules();
			return new PolicyView(p.getId(), p.getSpaceId(), p.getVersion(), p.getStartDate(), r.intervalMin(),
					r.minDurationMin(), r.maxDurationMin(), r.noticeMin(), r.bufferMin(), r.holdMin(), r.graceMin(),
					r.depositBps(), r.cancelMin(), r.terms());
		}

	}

}
