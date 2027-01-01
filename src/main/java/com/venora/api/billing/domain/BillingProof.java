package com.venora.api.billing.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Private evidence attached to a subscription payment. */
@Entity
@Table(schema = "billing", name = "billing_proofs")
public class BillingProof extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID subscriptionPaymentId;

	@Column(nullable = false, updatable = false)
	private String objectKey;

	@Column(nullable = false, updatable = false)
	private String mimeType;

	@Column(nullable = false, updatable = false)
	private Instant uploadedAt;

	protected BillingProof() {
	}

	public BillingProof(UUID businessId, UUID subscriptionPaymentId, String objectKey, String mimeType,
			Instant uploadedAt) {
		this.businessId = businessId;
		this.subscriptionPaymentId = subscriptionPaymentId;
		this.objectKey = objectKey;
		this.mimeType = mimeType;
		this.uploadedAt = uploadedAt;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getSubscriptionPaymentId() {
		return subscriptionPaymentId;
	}

	public String getObjectKey() {
		return objectKey;
	}

	public String getMimeType() {
		return mimeType;
	}

}
