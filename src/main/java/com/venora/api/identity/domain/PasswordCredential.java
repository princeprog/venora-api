package com.venora.api.identity.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Kept apart from {@link User} so account queries never load the hash. */
@Entity
@Table(schema = "identity", name = "password_credentials")
public class PasswordCredential extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID userId;

	@Column(nullable = false)
	private String passwordHash;

	@Column(nullable = false)
	private Instant changedAt;

	protected PasswordCredential() {
	}

	public PasswordCredential(UUID userId, String passwordHash, Instant changedAt) {
		this.userId = userId;
		this.passwordHash = passwordHash;
		this.changedAt = changedAt;
	}

	public void change(String passwordHash, Instant changedAt) {
		this.passwordHash = passwordHash;
		this.changedAt = changedAt;
	}

	public UUID getUserId() {
		return userId;
	}

	public String getPasswordHash() {
		return passwordHash;
	}

}
