package com.venora.api.billing.domain;

import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** One frozen charge on a subscription invoice. */
@Entity
@Immutable
@Table(schema = "billing", name = "subscription_lines")
public class SubscriptionLine extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID invoiceId;

	@Column(updatable = false)
	private UUID planId;

	@Column(nullable = false, updatable = false)
	private String description;

	@Column(nullable = false, updatable = false)
	private int quantity;

	@Column(nullable = false, updatable = false)
	private long unitPrice;

	@Column(nullable = false, updatable = false)
	private long amount;

	protected SubscriptionLine() {
	}

	public SubscriptionLine(SubscriptionInvoice invoice, UUID planId, String description, int quantity,
			long unitPrice) {
		this.businessId = invoice.getBusinessId();
		this.invoiceId = invoice.getId();
		this.planId = planId;
		this.description = description;
		this.quantity = quantity;
		this.unitPrice = unitPrice;
		this.amount = quantity * unitPrice;
	}

	public UUID getInvoiceId() {
		return invoiceId;
	}

	public String getDescription() {
		return description;
	}

	public int getQuantity() {
		return quantity;
	}

	public long getUnitPrice() {
		return unitPrice;
	}

	public long getAmount() {
		return amount;
	}

}
