package com.venora.api.billing.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** What a business owes Venora for one term. Lines are frozen when it is issued. */
@Entity
@Table(schema = "billing", name = "subscription_invoices")
public class SubscriptionInvoice extends BaseEntity {

	public enum Kind {

		FIRST, RENEWAL;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	public enum State {

		OPEN, PAID, VOID;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID subscriptionId;

	@Column(nullable = false, updatable = false)
	private UUID planId;

	@Column(nullable = false, updatable = false)
	private long seq;

	@Column(nullable = false, updatable = false)
	private String number;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Kind kind;

	@Column(nullable = false, updatable = false)
	private LocalDate periodStart;

	@Column(nullable = false, updatable = false)
	private LocalDate periodEnd;

	@Column(nullable = false, updatable = false)
	private Instant issuedAt;

	@Column(nullable = false, updatable = false)
	private Instant dueAt;

	@Column(nullable = false, updatable = false)
	private String currency = "PHP";

	@Column(nullable = false, updatable = false)
	private long total;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.OPEN;

	private Instant paidAt;

	private String voidReason;

	protected SubscriptionInvoice() {
	}

	public SubscriptionInvoice(Subscription subscription, UUID planId, long seq, Kind kind, LocalDate periodStart,
			LocalDate periodEnd, Instant issuedAt, Instant dueAt, long total) {
		this.businessId = subscription.getBusinessId();
		this.subscriptionId = subscription.getId();
		this.planId = planId;
		this.seq = seq;
		this.number = "VEN-%06d".formatted(seq);
		this.kind = kind;
		this.periodStart = periodStart;
		this.periodEnd = periodEnd;
		this.issuedAt = issuedAt;
		this.dueAt = dueAt;
		this.total = total;
	}

	public void markPaid(Instant at) {
		if (state != State.OPEN) {
			throw ApiException.conflict("invoice_closed", "This invoice is " + state.value() + ".");
		}
		state = State.PAID;
		paidAt = at;
	}

	public void voidWith(String reason) {
		if (state != State.OPEN) {
			throw ApiException.conflict("invoice_closed", "This invoice is " + state.value() + ".");
		}
		state = State.VOID;
		voidReason = reason;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getSubscriptionId() {
		return subscriptionId;
	}

	public UUID getPlanId() {
		return planId;
	}

	public String getNumber() {
		return number;
	}

	public Kind getKind() {
		return kind;
	}

	public LocalDate getPeriodStart() {
		return periodStart;
	}

	public LocalDate getPeriodEnd() {
		return periodEnd;
	}

	public Instant getIssuedAt() {
		return issuedAt;
	}

	public Instant getDueAt() {
		return dueAt;
	}

	public String getCurrency() {
		return currency;
	}

	public long getTotal() {
		return total;
	}

	public State getState() {
		return state;
	}

	public Instant getPaidAt() {
		return paidAt;
	}

	public String getVoidReason() {
		return voidReason;
	}

}
