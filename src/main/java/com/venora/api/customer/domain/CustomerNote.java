package com.venora.api.customer.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A staff note about a guest. Internal only, and never changed once written. */
@Entity
@Immutable
@Table(schema = "customer", name = "customer_notes")
public class CustomerNote extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID customerId;

	@Column(nullable = false, updatable = false)
	private UUID authorId;

	@Column(nullable = false, updatable = false)
	private String note;

	@Column(nullable = false, updatable = false)
	private Instant recordedAt;

	protected CustomerNote() {
	}

	public CustomerNote(UUID businessId, UUID customerId, UUID authorId, String note, Instant recordedAt) {
		this.businessId = businessId;
		this.customerId = customerId;
		this.authorId = authorId;
		this.note = note;
		this.recordedAt = recordedAt;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public UUID getAuthorId() {
		return authorId;
	}

	public String getNote() {
		return note;
	}

	public Instant getRecordedAt() {
		return recordedAt;
	}

}
