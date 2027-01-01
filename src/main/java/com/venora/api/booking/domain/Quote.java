package com.venora.api.booking.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A priced offer for one space and time. Its lines and terms are the snapshot a booking keeps. */
@Entity
@Immutable
@Table(schema = "booking", name = "quotes")
public class Quote extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false, updatable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private UUID policyId;

	@Column(updatable = false)
	private UUID customerId;

	@Column(updatable = false)
	private UUID voucherId;

	@Column(nullable = false, updatable = false)
	private Instant startsAt;

	@Column(nullable = false, updatable = false)
	private Instant endsAt;

	@Column(nullable = false, updatable = false)
	private Instant expiresAt;

	@Column(nullable = false, updatable = false)
	private long total;

	@Column(nullable = false, updatable = false)
	private long deposit;

	@Column(nullable = false, updatable = false)
	private String currency = "PHP";

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(nullable = false, updatable = false)
	private Map<String, Object> terms;

	protected Quote() {
	}

	public Quote(UUID businessId, UUID branchId, UUID spaceId, UUID policyId, Instant startsAt, Instant endsAt,
			Instant expiresAt, long total, long deposit, Map<String, Object> terms) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.spaceId = spaceId;
		this.policyId = policyId;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.expiresAt = expiresAt;
		this.total = total;
		this.deposit = deposit;
		this.terms = terms;
	}

	/** Before saving: the guest this price is for and the voucher it applies. */
	public void forGuest(UUID customerId, UUID voucherId) {
		this.customerId = customerId;
		this.voucherId = voucherId;
	}

	public UUID getCustomerId() {
		return customerId;
	}

	public UUID getVoucherId() {
		return voucherId;
	}

	@SuppressWarnings("unchecked")
	public long voucherDiscount() {
		Object discounts = terms.get("discounts");
		if (discounts instanceof Map<?, ?> map && map.get("voucher") instanceof Map<?, ?> voucher) {
			return ((Number) ((Map<String, Object>) voucher).get("amount")).longValue();
		}
		return 0;
	}

	public boolean isExpired(Instant now) {
		return !now.isBefore(expiresAt);
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public UUID getPolicyId() {
		return policyId;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public Instant getEndsAt() {
		return endsAt;
	}

	public Instant getExpiresAt() {
		return expiresAt;
	}

	public long getTotal() {
		return total;
	}

	public long getDeposit() {
		return deposit;
	}

	public String getCurrency() {
		return currency;
	}

	public Map<String, Object> getTerms() {
		return terms;
	}

	/** A number from the terms snapshot, such as {@code holdMin}. */
	public int termInt(String key) {
		return ((Number) terms.get(key)).intValue();
	}

}
