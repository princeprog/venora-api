package com.venora.api.billing.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(schema = "billing", name = "plan_features")
public class PlanFeature extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID planId;

	@Column(nullable = false, updatable = false)
	private String featureCode;

	@Column(nullable = false)
	private boolean enabled;

	/** Null means unlimited. */
	private Integer limitValue;

	protected PlanFeature() {
	}

	public UUID getPlanId() {
		return planId;
	}

	public String getFeatureCode() {
		return featureCode;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public Integer getLimitValue() {
		return limitValue;
	}

}
