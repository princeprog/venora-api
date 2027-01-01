package com.venora.api.identity.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A reset link the platform admin shares after confirming who the person is. */
@Entity
@Table(schema = "identity", name = "password_resets")
public class PasswordReset extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID userId;

	@Column(nullable = false, updatable = false)
	private UUID issuedBy;

	@Column(nullable = false, updatable = false)
	private String tokenDigest;

	@Column(nullable = false)
	private Instant expiresAt;

	private Instant usedAt;

	private Instant revokedAt;

	protected PasswordReset() {
	}

	public PasswordReset(UUID userId, UUID issuedBy, String tokenDigest, Instant expiresAt) {
		this.userId = userId;
		this.issuedBy = issuedBy;
		this.tokenDigest = tokenDigest;
		this.expiresAt = expiresAt;
	}

	public boolean isUsable(Instant now) {
		return usedAt == null && revokedAt == null && now.isBefore(expiresAt);
	}

	public void use(Instant now) {
		usedAt = now;
	}

	public void revoke(Instant now) {
		if (usedAt == null && revokedAt == null) {
			revokedAt = now;
		}
	}

	public UUID getUserId() {
		return userId;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

}
