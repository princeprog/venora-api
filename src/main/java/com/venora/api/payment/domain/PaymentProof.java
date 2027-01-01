package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A screenshot or PDF attached to an attempt, kept in private storage. Evidence only; it confirms nothing. */
@Entity
@Table(schema = "payment", name = "payment_proofs")
public class PaymentProof extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID attemptId;

	@Column(nullable = false, updatable = false)
	private String objectKey;

	@Column(nullable = false, updatable = false)
	private String mimeType;

	@Column(nullable = false, updatable = false)
	private Instant uploadedAt;

	protected PaymentProof() {
	}

	public PaymentProof(UUID businessId, UUID attemptId, String objectKey, String mimeType, Instant uploadedAt) {
		this.businessId = businessId;
		this.attemptId = attemptId;
		this.objectKey = objectKey;
		this.mimeType = mimeType;
		this.uploadedAt = uploadedAt;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getAttemptId() {
		return attemptId;
	}

	public String getObjectKey() {
		return objectKey;
	}

	public String getMimeType() {
		return mimeType;
	}

	public Instant getUploadedAt() {
		return uploadedAt;
	}

}
