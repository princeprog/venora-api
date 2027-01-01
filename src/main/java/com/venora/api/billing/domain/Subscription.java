package com.venora.api.billing.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** The business's current plan term. One open row per business. */
@Entity
@Table(schema = "billing", name = "subscriptions")
public class Subscription extends BaseEntity {

	public enum State {

		TRIALING, ACTIVE, PAST_DUE, CANCELED, EXPIRED, SUSPENDED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false)
	private UUID planId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state;

	private Instant trialStart;

	private Instant trialEnd;

	private Instant termStart;

	private Instant termEnd;

	private Instant graceEnd;

	private Instant cancelAt;

	private Instant closedAt;

	protected Subscription() {
	}

	public static Subscription trial(UUID businessId, UUID planId, Instant now, int trialDays) {
		Subscription s = new Subscription();
		s.businessId = businessId;
		s.planId = planId;
		s.state = State.TRIALING;
		s.trialStart = now;
		s.trialEnd = now.plus(Duration.ofDays(trialDays));
		return s;
	}

	public void changeState(State next) {
		this.state = next;
	}

	public void startTerm(Instant start, Instant end) {
		this.termStart = start;
		this.termEnd = end;
		this.graceEnd = null;
		this.cancelAt = null;
		if (state != State.SUSPENDED) {
			this.state = State.ACTIVE;
		}
	}

	/** Undoes a scheduled cancellation before it takes effect. */
	public void resume(State next) {
		this.cancelAt = null;
		this.state = next;
	}

	/** A renewal missed its date: normal access continues until {@code graceEnd}. */
	public void enterGrace(Instant graceEnd) {
		this.graceEnd = graceEnd;
		this.state = State.PAST_DUE;
	}

	public void scheduleCancel(Instant at) {
		this.cancelAt = at;
		this.state = State.CANCELED;
	}

	public void changePlan(UUID planId) {
		this.planId = planId;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getPlanId() {
		return planId;
	}

	public State getState() {
		return state;
	}

	public Instant getTrialStart() {
		return trialStart;
	}

	public Instant getTrialEnd() {
		return trialEnd;
	}

	public Instant getTermStart() {
		return termStart;
	}

	public Instant getTermEnd() {
		return termEnd;
	}

	public Instant getGraceEnd() {
		return graceEnd;
	}

	public Instant getCancelAt() {
		return cancelAt;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

}
