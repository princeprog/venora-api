package com.venora.api.platform.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.platform.domain.SupportCase;
import com.venora.api.platform.domain.SupportCaseRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/** Support cases: the only way the platform team can read a venue's records. */
@Service
public class SupportAccess {

	private final SupportCaseRepository cases;

	private final ActivityRecorder activity;

	private final Clock clock;

	SupportAccess(SupportCaseRepository cases, ActivityRecorder activity, Clock clock) {
		this.cases = cases;
		this.activity = activity;
		this.clock = clock;
	}

	@Transactional
	public SupportCaseView open(UUID businessId, String purpose, String contact, int hours) {
		UUID adminId = CurrentUser.requirePlatformAdmin().userId();
		if (hours < 1 || hours > 72) {
			throw ApiException.invalidField("hours", "Choose between 1 and 72 hours.");
		}
		Instant now = Instant.now(clock);
		SupportCase supportCase = cases.save(
				new SupportCase(businessId, adminId, null, contact, purpose, now.plus(Duration.ofHours(hours))));
		activity.record(new ActivityRecorder.Entry(businessId, adminId, supportCase.getId(), "support_case.opened",
				"support_case", supportCase.getId(), null, Map.of("hours", hours), purpose));
		return SupportCaseView.of(supportCase, now);
	}

	@Transactional
	public SupportCaseView close(UUID caseId, String outcome) {
		UUID adminId = CurrentUser.requirePlatformAdmin().userId();
		SupportCase supportCase = cases.findById(caseId).orElseThrow(() -> ApiException.notFound("Support case"));
		Instant now = Instant.now(clock);
		if (supportCase.getState() == SupportCase.State.OPEN) {
			supportCase.close(outcome, now);
			activity.record(new ActivityRecorder.Entry(supportCase.getBusinessId(), adminId, supportCase.getId(),
					"support_case.closed", "support_case", supportCase.getId(), null, null, outcome));
		}
		return SupportCaseView.of(supportCase, now);
	}

	@Transactional(readOnly = true)
	public List<SupportCaseView> list(UUID businessId) {
		CurrentUser.requirePlatformAdmin();
		Instant now = Instant.now(clock);
		List<SupportCase> found = businessId == null ? cases.findByStateOrderByCreatedAtDesc(SupportCase.State.OPEN)
				: cases.findByBusinessIdOrderByCreatedAtDesc(businessId);
		return found.stream().map(c -> SupportCaseView.of(c, now)).toList();
	}

	/** The signed-in admin's case that currently grants access to this business, if any. */
	@Transactional(readOnly = true)
	public Optional<UUID> openCaseFor(UUID businessId) {
		UUID adminId = CurrentUser.id();
		Instant now = Instant.now(clock);
		return cases.findByBusinessIdAndAssignedAdminIdAndState(businessId, adminId, SupportCase.State.OPEN)
			.stream()
			.filter(c -> c.grantsAccess(now))
			.map(SupportCase::getId)
			.findFirst();
	}

	public record SupportCaseView(UUID id, UUID businessId, String purpose, String contact, String state,
			Instant accessUntil, boolean grantsAccess, String outcome, Instant closedAt, Instant openedAt) {

		static SupportCaseView of(SupportCase c, Instant now) {
			return new SupportCaseView(c.getId(), c.getBusinessId(), c.getPurpose(), c.getContact(),
					c.getState().name().toLowerCase(), c.getAccessUntil(), c.grantsAccess(now), c.getOutcome(),
					c.getClosedAt(), c.getCreatedAt());
		}

	}

}
