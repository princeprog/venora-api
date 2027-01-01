package com.venora.api.venue.domain;

import java.time.Instant;
import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** What a guest books. Archived spaces keep their bookings and reports. */
@Entity
@Table(schema = "venue", name = "spaces")
public class Space extends BaseEntity {

	public enum Status {

		ACTIVE, INACTIVE, ARCHIVED;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	@Column(nullable = false)
	private UUID categoryId;

	@Column(nullable = false)
	private String name;

	private String description;

	@Column(nullable = false)
	private int capacity;

	/** Centavos per hour. */
	@Column(nullable = false)
	private long baseHourly;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status = Status.ACTIVE;

	private Instant publishedAt;

	protected Space() {
	}

	public Space(UUID businessId, UUID branchId, UUID categoryId, String name, String description, int capacity,
			long baseHourly) {
		this.businessId = businessId;
		this.branchId = branchId;
		update(categoryId, name, description, capacity, baseHourly);
	}

	public void update(UUID categoryId, String name, String description, int capacity, long baseHourly) {
		this.categoryId = categoryId;
		this.name = name.strip();
		this.description = description;
		this.capacity = capacity;
		this.baseHourly = baseHourly;
	}

	public void changeStatus(Status status) {
		this.status = status;
		if (status != Status.ACTIVE) {
			publishedAt = null;
		}
	}

	public void publish(Instant now) {
		if (publishedAt == null) {
			publishedAt = now;
		}
	}

	public void unpublish() {
		publishedAt = null;
	}

	public boolean isBookable() {
		return status == Status.ACTIVE;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getCategoryId() {
		return categoryId;
	}

	public String getName() {
		return name;
	}

	public String getDescription() {
		return description;
	}

	public int getCapacity() {
		return capacity;
	}

	public long getBaseHourly() {
		return baseHourly;
	}

	public Status getStatus() {
		return status;
	}

	public Instant getPublishedAt() {
		return publishedAt;
	}

}
