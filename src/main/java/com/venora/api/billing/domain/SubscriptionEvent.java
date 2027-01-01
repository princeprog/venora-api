package com.venora.api.billing.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Append-only history of plan and state changes. */
@Entity
@Immutable
@Table(schema = "billing", name = "subscription_events")
public class SubscriptionEvent extends BaseEntity {

	@Column(nullable = false)
	private UUID businessId;

	@Column(nullable = false)
	private UUID subscriptionId;

	private UUID actorId;

	private UUID planId;

	@Enumerated(EnumType.STRING)
	private Subscription.State fromState;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Subscription.State toState;

	private String reason;

	@Column(nullable = false)
	private Instant effectiveAt;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false)
	private Map<String, Object> details;

	protected SubscriptionEvent() {
	}

	public SubscriptionEvent(Subscription subscription, UUID actorId, Subscription.State fromState, String reason,
			Instant effectiveAt, Map<String, Object> details) {
		this.businessId = subscription.getBusinessId();
		this.subscriptionId = subscription.getId();
		this.actorId = actorId;
		this.planId = subscription.getPlanId();
		this.fromState = fromState;
		this.toState = subscription.getState();
		this.reason = reason;
		this.effectiveAt = effectiveAt;
		this.details = details == null ? Map.of() : details;
	}

	public UUID getSubscriptionId() {
		return subscriptionId;
	}

	public Subscription.State getFromState() {
		return fromState;
	}

	public Subscription.State getToState() {
		return toState;
	}

	public String getReason() {
		return reason;
	}

	public Instant getEffectiveAt() {
		return effectiveAt;
	}

	public UUID getActorId() {
		return actorId;
	}

	public Map<String, Object> getDetails() {
		return details;
	}

}
