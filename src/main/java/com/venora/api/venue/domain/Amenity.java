package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(schema = "venue", name = "amenities")
public class Amenity extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false)
	private String name;

	protected Amenity() {
	}

	public Amenity(UUID businessId, String name) {
		this.businessId = businessId;
		this.name = name.strip();
	}

	public void rename(String name) {
		this.name = name.strip();
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public String getName() {
		return name;
	}

}
