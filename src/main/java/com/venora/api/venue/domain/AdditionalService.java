package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** An extra sold with a booking. The venue decides whether it counts toward the deposit. */
@Entity
@Table(schema = "venue", name = "additional_services")
public class AdditionalService extends BaseEntity {

	public enum Kind {

		RENTAL, CONSUMABLE, SERVICE;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Kind kind;

	/** Centavos. */
	@Column(nullable = false)
	private long price;

	@Column(nullable = false)
	private int unitsRequired;

	@Column(nullable = false)
	private boolean depositEligible;

	@Column(nullable = false)
	private boolean active = true;

	/** Written only by {@code StockService}, together with a stock movement. */
	@Column(insertable = false, updatable = false)
	private Integer stockOnHand;

	protected AdditionalService() {
	}

	public AdditionalService(UUID businessId, UUID branchId, String name, Kind kind, long price, int unitsRequired,
			boolean depositEligible) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.kind = kind;
		update(name, price, unitsRequired, depositEligible);
	}

	public void update(String name, long price, int unitsRequired, boolean depositEligible) {
		this.name = name.strip();
		this.price = price;
		this.unitsRequired = unitsRequired;
		this.depositEligible = depositEligible;
	}

	public void setActive(boolean active) {
		this.active = active;
	}

	public Integer getStockOnHand() {
		return stockOnHand;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public String getName() {
		return name;
	}

	public Kind getKind() {
		return kind;
	}

	public long getPrice() {
		return price;
	}

	public int getUnitsRequired() {
		return unitsRequired;
	}

	public boolean isDepositEligible() {
		return depositEligible;
	}

	public boolean isActive() {
		return active;
	}

}
