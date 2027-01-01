package com.venora.api.platform.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Append-only audit record. The database rejects updates and deletes. */
@Entity
@Immutable
@Table(schema = "platform", name = "activity_logs")
public class ActivityLog extends BaseEntity {

	private UUID businessId;

	private UUID actorId;

	private UUID caseId;

	@Column(nullable = false)
	private String action;

	@Column(nullable = false)
	private String subjectKind;

	@Column(nullable = false)
	private UUID subjectId;

	@JdbcTypeCode(SqlTypes.JSON)
	private Map<String, Object> before;

	@JdbcTypeCode(SqlTypes.JSON)
	private Map<String, Object> after;

	private String reason;

	@Column(nullable = false)
	private Instant occurredAt;

	protected ActivityLog() {
	}

	public ActivityLog(UUID businessId, UUID actorId, UUID caseId, String action, String subjectKind, UUID subjectId,
			Map<String, Object> before, Map<String, Object> after, String reason, Instant occurredAt) {
		this.businessId = businessId;
		this.actorId = actorId;
		this.caseId = caseId;
		this.action = action;
		this.subjectKind = subjectKind;
		this.subjectId = subjectId;
		this.before = before;
		this.after = after;
		this.reason = reason;
		this.occurredAt = occurredAt;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getActorId() {
		return actorId;
	}

	public UUID getCaseId() {
		return caseId;
	}

	public String getAction() {
		return action;
	}

	public String getSubjectKind() {
		return subjectKind;
	}

	public UUID getSubjectId() {
		return subjectId;
	}

	public Map<String, Object> getBefore() {
		return before;
	}

	public Map<String, Object> getAfter() {
		return after;
	}

	public String getReason() {
		return reason;
	}

	public Instant getOccurredAt() {
		return occurredAt;
	}

}
