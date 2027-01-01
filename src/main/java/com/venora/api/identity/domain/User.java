package com.venora.api.identity.domain;

import java.time.Instant;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A person's Venora account. An account alone grants no access to any business. */
@Entity
@Table(schema = "identity", name = "users")
public class User extends BaseEntity {

	public enum State {

		ACTIVE, DISABLED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false)
	private String email;

	@Column(nullable = false)
	private String name;

	private String phone;

	private Instant verifiedAt;

	@Column(nullable = false)
	private boolean platformAdmin;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private State state = State.ACTIVE;

	protected User() {
	}

	public User(String email, String name, boolean platformAdmin) {
		this.email = email.strip();
		this.name = name.strip();
		this.platformAdmin = platformAdmin;
	}

	public void updateProfile(String name, String phone) {
		this.name = name.strip();
		this.phone = phone == null || phone.isBlank() ? null : phone.strip();
	}

	public void disable() {
		this.state = State.DISABLED;
	}

	public void enable() {
		this.state = State.ACTIVE;
	}

	public boolean isActive() {
		return state == State.ACTIVE;
	}

	public String getEmail() {
		return email;
	}

	public String getName() {
		return name;
	}

	public String getPhone() {
		return phone;
	}

	public Instant getVerifiedAt() {
		return verifiedAt;
	}

	public boolean isPlatformAdmin() {
		return platformAdmin;
	}

	public State getState() {
		return state;
	}

}
