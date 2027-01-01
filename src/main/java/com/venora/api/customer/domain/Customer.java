package com.venora.api.customer.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A guest of one business, found again by a verified email or phone. */
@Entity
@Table(schema = "customer", name = "customers")
public class Customer extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	private UUID userId;

	private UUID mergedIntoId;

	@Column(nullable = false)
	private String name;

	private String email;

	private String phone;

	private Instant verifiedAt;

	protected Customer() {
	}

	public Customer(UUID businessId, String name, String email, String phone) {
		this.businessId = businessId;
		this.name = name.strip();
		this.email = email;
		this.phone = phone;
	}

	/** Adds a contact the record was missing. Existing contacts never change here. */
	public void addMissing(String email, String phone) {
		if (this.email == null && email != null) {
			this.email = email;
		}
		if (this.phone == null && phone != null) {
			this.phone = phone;
		}
	}

	public void markVerified(Instant at) {
		if (verifiedAt == null) {
			verifiedAt = at;
		}
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getUserId() {
		return userId;
	}

	public UUID getMergedIntoId() {
		return mergedIntoId;
	}

	public String getName() {
		return name;
	}

	public String getEmail() {
		return email;
	}

	public String getPhone() {
		return phone;
	}

	public Instant getVerifiedAt() {
		return verifiedAt;
	}

}
