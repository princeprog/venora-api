package com.venora.api.payment.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** What the receipt said when it was issued, so later edits to names or rates never change it. */
@Entity
@Table(schema = "payment", name = "receipts")
public class Receipt extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID paymentId;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, updatable = false)
	private Map<String, Object> snapshot;

	@Column(nullable = false, updatable = false)
	private Instant issuedAt;

	private Instant sentAt;

	protected Receipt() {
	}

	public Receipt(UUID businessId, UUID paymentId, Map<String, Object> snapshot, Instant issuedAt) {
		this.businessId = businessId;
		this.paymentId = paymentId;
		this.snapshot = snapshot;
		this.issuedAt = issuedAt;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getPaymentId() {
		return paymentId;
	}

	public Map<String, Object> getSnapshot() {
		return snapshot;
	}

	public Instant getIssuedAt() {
		return issuedAt;
	}

}
