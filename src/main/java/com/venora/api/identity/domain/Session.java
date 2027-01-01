package com.venora.api.identity.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A signed-in browser. Only the digest of its cookie token is stored. */
@Entity
@Table(schema = "identity", name = "sessions")
public class Session extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID userId;

	@Column(nullable = false, updatable = false)
	private String tokenDigest;

	@Column(nullable = false)
	private Instant expiresAt;

	private Instant revokedAt;

	@Column(nullable = false)
	private Instant lastSeenAt;

	protected Session() {
	}

	public Session(UUID userId, String tokenDigest, Instant now, Duration ttl) {
		this.userId = userId;
		this.tokenDigest = tokenDigest;
		this.lastSeenAt = now;
		this.expiresAt = now.plus(ttl);
	}

	public boolean isUsable(Instant now, Duration idleTimeout) {
		return revokedAt == null && now.isBefore(expiresAt) && now.isBefore(lastSeenAt.plus(idleTimeout));
	}

	/** Returns true when the stored time changed. Writes at most every five minutes. */
	public boolean touch(Instant now) {
		if (Duration.between(lastSeenAt, now).compareTo(Duration.ofMinutes(5)) < 0) {
			return false;
		}
		lastSeenAt = now;
		return true;
	}

	public void revoke(Instant now) {
		if (revokedAt == null) {
			revokedAt = now;
		}
	}

	public UUID getUserId() {
		return userId;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public Instant getRevokedAt() {
		return revokedAt;
	}

}
