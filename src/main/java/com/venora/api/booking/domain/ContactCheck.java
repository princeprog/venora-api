package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A one-time code sent to a guest's email or phone. Only the code's digest is stored. */
@Entity
@Table(schema = "booking", name = "contact_checks")
public class ContactCheck extends BaseEntity {

	public static final int MAX_ATTEMPTS = 5;

	public enum Channel {

		EMAIL, PHONE;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	public enum Purpose {

		BOOKING, LINK_RECOVERY, CHANGE;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	public enum State {

		PENDING, VERIFIED, FAILED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	private UUID customerId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Channel channel;

	@Column(nullable = false, updatable = false)
	private String destination;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Purpose purpose;

	@Column(nullable = false, updatable = false)
	private String codeDigest;

	@Column(nullable = false)
	private int attempts;

	@Column(nullable = false, updatable = false)
	private Instant expiresAt;

	private Instant verifiedAt;

	private Instant usedAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.PENDING;

	protected ContactCheck() {
	}

	public ContactCheck(UUID businessId, Channel channel, String destination, Purpose purpose, String codeDigest,
			Instant expiresAt) {
		this(businessId, null, channel, destination, purpose, codeDigest, expiresAt);
	}

	public ContactCheck(UUID businessId, UUID customerId, Channel channel, String destination, Purpose purpose,
			String codeDigest, Instant expiresAt) {
		this.customerId = customerId;
		this.businessId = businessId;
		this.channel = channel;
		this.destination = destination;
		this.purpose = purpose;
		this.codeDigest = codeDigest;
		this.expiresAt = expiresAt;
	}

	/** Records one try. Returns whether the code matched. */
	public boolean attempt(String digest, Instant now) {
		attempts++;
		if (digest.equals(codeDigest)) {
			state = State.VERIFIED;
			verifiedAt = now;
			return true;
		}
		if (attempts >= MAX_ATTEMPTS) {
			state = State.FAILED;
		}
		return false;
	}

	public boolean isExpired(Instant now) {
		return !now.isBefore(expiresAt);
	}

	public void use(UUID customerId, Instant now) {
		this.customerId = customerId;
		this.usedAt = now;
	}

	/** Marks a check for an existing customer as used. */
	public void use(Instant now) {
		this.usedAt = now;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public Channel getChannel() {
		return channel;
	}

	public String getDestination() {
		return destination;
	}

	public Purpose getPurpose() {
		return purpose;
	}

	public int getAttempts() {
		return attempts;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public Instant getVerifiedAt() {
		return verifiedAt;
	}

	public Instant getUsedAt() {
		return usedAt;
	}

	public State getState() {
		return state;
	}

}
