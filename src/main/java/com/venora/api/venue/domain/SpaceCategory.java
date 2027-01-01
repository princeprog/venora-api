package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(schema = "venue", name = "space_categories")
public class SpaceCategory extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false)
	private String name;

	private String sport;

	private String description;

	protected SpaceCategory() {
	}

	public SpaceCategory(UUID businessId, String name, String sport, String description) {
		this.businessId = businessId;
		update(name, sport, description);
	}

	public void update(String name, String sport, String description) {
		this.name = name.strip();
		this.sport = sport;
		this.description = description;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public String getName() {
		return name;
	}

	public String getSport() {
		return sport;
	}

	public String getDescription() {
		return description;
	}

}
