package com.venora.api.platform.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.platform.domain.ActivityLog;
import com.venora.api.platform.domain.ActivityLogRepository;
import com.venora.api.shared.security.CurrentUser;

/** Writes audit history inside the caller's transaction, so the change and its record commit together. */
@Service
public class ActivityRecorder {

	private final ActivityLogRepository logs;

	private final Clock clock;

	ActivityRecorder(ActivityLogRepository logs, Clock clock) {
		this.logs = logs;
		this.clock = clock;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void record(Entry entry) {
		UUID actor = entry.actorId() != null ? entry.actorId() : CurrentUser.findId().orElse(null);
		logs.save(new ActivityLog(entry.businessId(), actor, entry.caseId(), entry.action(), entry.subjectKind(),
				entry.subjectId(), entry.before(), entry.after(), entry.reason(), Instant.now(clock)));
	}

	/** Short form for the common case. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(UUID businessId, String action, String subjectKind, UUID subjectId, Map<String, Object> before,
			Map<String, Object> after, String reason) {
		record(new Entry(businessId, null, null, action, subjectKind, subjectId, before, after, reason));
	}

	/** Whether the business has any entry with this action. */
	@Transactional(readOnly = true)
	public boolean exists(UUID businessId, String action) {
		return logs.existsByBusinessIdAndAction(businessId, action);
	}

	public record Entry(UUID businessId, UUID actorId, UUID caseId, String action, String subjectKind, UUID subjectId,
			Map<String, Object> before, Map<String, Object> after, String reason) {
	}

}
