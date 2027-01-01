package com.venora.api.billing.domain;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A plan version fixes its price and limits. Terms change by adding a version. */
@Entity
@Table(schema = "billing", name = "subscription_plans")
public class SubscriptionPlan extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private String code;

	@Column(nullable = false, updatable = false)
	private int version;

	@Column(nullable = false)
	private String name;

	@Column(nullable = false, updatable = false)
	private String cycle;

	/** Centavos. */
	@Column(nullable = false, updatable = false)
	private long price;

	@Column(nullable = false, updatable = false)
	private String currency;

	@Column(nullable = false)
	private int trialDays;

	@Column(nullable = false)
	private int graceDays;

	@Column(nullable = false)
	private boolean available;

	protected SubscriptionPlan() {
	}

	public String getCode() {
		return code;
	}

	public int getVersion() {
		return version;
	}

	public String getName() {
		return name;
	}

	public String getCycle() {
		return cycle;
	}

	public long getPrice() {
		return price;
	}

	public String getCurrency() {
		return currency;
	}

	public int getTrialDays() {
		return trialDays;
	}

	public int getGraceDays() {
		return graceDays;
	}

	public boolean isAvailable() {
		return available;
	}

}
