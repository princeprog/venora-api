package com.venora.api.customer.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Table;

/** A discount code. Percent values are basis points; amount values are centavos. Deactivated, never deleted. */
@Entity
@Table(schema = "customer", name = "vouchers")
public class Voucher extends BaseEntity {

	public enum Kind {

		PERCENT, AMOUNT;

		@EnumeratedValue
		private final String value = name().toLowerCase();

		public String value() {
			return value;
		}

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private String code;

	private String description;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Kind kind;

	@Column(nullable = false, updatable = false)
	private long value;

	@Column(nullable = false)
	private Instant startsAt;

	@Column(nullable = false)
	private Instant endsAt;

	private Integer maxUses;

	private Integer perGuest;

	@Column(nullable = false)
	private boolean active = true;

	@Column(updatable = false)
	private UUID createdBy;

	protected Voucher() {
	}

	public Voucher(UUID businessId, String code, String description, Kind kind, long value, Instant startsAt,
			Instant endsAt, Integer maxUses, Integer perGuest, UUID createdBy) {
		this.businessId = businessId;
		this.code = code;
		this.description = description;
		this.kind = kind;
		this.value = value;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.maxUses = maxUses;
		this.perGuest = perGuest;
		this.createdBy = createdBy;
	}

	public boolean openAt(Instant at) {
		return active && !at.isBefore(startsAt) && at.isBefore(endsAt);
	}

	/** The discount on {@code base} centavos of rental: a percent of it, or the amount up to all of it. */
	public long discountOn(long base) {
		if (base <= 0) {
			return 0;
		}
		return kind == Kind.PERCENT ? com.venora.api.shared.money.Money.percent(base, (int) value) : Math.min(value, base);
	}

	public void update(String description, Instant endsAt, Integer maxUses, Integer perGuest, boolean active) {
		this.description = description;
		this.endsAt = endsAt;
		this.maxUses = maxUses;
		this.perGuest = perGuest;
		this.active = active;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public String getCode() {
		return code;
	}

	public String getDescription() {
		return description;
	}

	public Kind getKind() {
		return kind;
	}

	public long getValue() {
		return value;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public Instant getEndsAt() {
		return endsAt;
	}

	public Integer getMaxUses() {
		return maxUses;
	}

	public Integer getPerGuest() {
		return perGuest;
	}

	public boolean isActive() {
		return active;
	}

}
