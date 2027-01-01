package com.venora.api.play.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * Money a player sent for a share. To the venue it is a payment attempt until staff verify it, then exactly one
 * payment of the booking; to the organizer it is the organizer's own record and never a venue receipt.
 */
@Entity
@Table(schema = "play", name = "contributions")
public class Contribution extends BaseEntity {

	public enum State {

		SUBMITTED, CONFIRMED, REJECTED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID shareId;

	@Column(updatable = false)
	private UUID attemptId;

	private UUID paymentId;

	private UUID confirmedBy;

	@Column(nullable = false, updatable = false)
	private String payerName;

	@Column(nullable = false, updatable = false)
	private long amount;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private SplitShare.Recipient recipient;

	@Column(updatable = false)
	private String reference;

	private Instant paidAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state;

	protected Contribution() {
	}

	/** A proof sent to the venue, waiting for staff. */
	public static Contribution toVenue(SplitShare share, UUID attemptId, String payerName, String reference) {
		Contribution c = new Contribution(share, payerName, reference);
		c.attemptId = attemptId;
		c.state = State.SUBMITTED;
		return c;
	}

	/** The organizer records money a player paid them. */
	public static Contribution toOrganizer(SplitShare share, String payerName, String reference, UUID confirmedBy,
			Instant at) {
		Contribution c = new Contribution(share, payerName, reference);
		c.state = State.CONFIRMED;
		c.confirmedBy = confirmedBy;
		c.paidAt = at;
		return c;
	}

	/** A player says they paid the organizer; the organizer confirms it when the money arrives. */
	public static Contribution sentToOrganizer(SplitShare share, String payerName, String reference) {
		Contribution c = new Contribution(share, payerName, reference);
		c.state = State.SUBMITTED;
		return c;
	}

	private Contribution(SplitShare share, String payerName, String reference) {
		this.businessId = share.getBusinessId();
		this.shareId = share.getId();
		this.payerName = payerName;
		this.amount = share.getAmountDue();
		this.recipient = share.getRecipient();
		this.reference = reference;
	}

	public void confirm(UUID paymentId, Instant at) {
		this.paymentId = paymentId;
		this.paidAt = at;
		this.state = State.CONFIRMED;
	}

	/** The organizer received a payment a player reported. */
	public void confirmByOrganizer(UUID by, Instant at) {
		this.confirmedBy = by;
		this.paidAt = at;
		this.state = State.CONFIRMED;
	}

	public void reject() {
		this.state = State.REJECTED;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getShareId() {
		return shareId;
	}

	public UUID getAttemptId() {
		return attemptId;
	}

	public UUID getPaymentId() {
		return paymentId;
	}

	public String getPayerName() {
		return payerName;
	}

	public long getAmount() {
		return amount;
	}

	public SplitShare.Recipient getRecipient() {
		return recipient;
	}

	public String getReference() {
		return reference;
	}

	public Instant getPaidAt() {
		return paidAt;
	}

	public State getState() {
		return state;
	}

}
