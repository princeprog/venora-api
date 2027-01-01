package com.venora.api.booking.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

@Entity
@Immutable
@Table(schema = "booking", name = "quote_lines")
public class QuoteLine extends BaseEntity {

	public enum Kind {

		RENTAL, EXTRA, DISCOUNT;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID quoteId;

	private UUID ruleId;

	private UUID serviceId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Kind kind;

	@Column(nullable = false)
	private String label;

	@Column(nullable = false)
	private BigDecimal quantity;

	@Column(nullable = false)
	private long unitPrice;

	@Column(nullable = false)
	private long amount;

	@Column(nullable = false)
	private boolean depositEligible;

	private Instant startsAt;

	private Instant endsAt;

	@Column(nullable = false)
	private int sortOrder;

	protected QuoteLine() {
	}

	public QuoteLine(UUID businessId, UUID quoteId, Kind kind, UUID ruleId, UUID serviceId, String label,
			BigDecimal quantity, long unitPrice, long amount, boolean depositEligible, Instant startsAt, Instant endsAt,
			int sortOrder) {
		this.businessId = businessId;
		this.quoteId = quoteId;
		this.kind = kind;
		this.ruleId = ruleId;
		this.serviceId = serviceId;
		this.label = label;
		this.quantity = quantity;
		this.unitPrice = unitPrice;
		this.amount = amount;
		this.depositEligible = depositEligible;
		this.startsAt = startsAt;
		this.endsAt = endsAt;
		this.sortOrder = sortOrder;
	}

	UUID getBusinessIdForCopy() {
		return businessId;
	}

	public UUID getQuoteId() {
		return quoteId;
	}

	public UUID getRuleId() {
		return ruleId;
	}

	public UUID getServiceId() {
		return serviceId;
	}

	public Kind getKind() {
		return kind;
	}

	public String getLabel() {
		return label;
	}

	public BigDecimal getQuantity() {
		return quantity;
	}

	public long getUnitPrice() {
		return unitPrice;
	}

	public long getAmount() {
		return amount;
	}

	public boolean isDepositEligible() {
		return depositEligible;
	}

	public Instant getStartsAt() {
		return startsAt;
	}

	public Instant getEndsAt() {
		return endsAt;
	}

	public int getSortOrder() {
		return sortOrder;
	}

}
