package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(schema = "venue", name = "space_amenities")
public class SpaceAmenity extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private UUID amenityId;

	protected SpaceAmenity() {
	}

	public SpaceAmenity(UUID businessId, UUID spaceId, UUID amenityId) {
		this.businessId = businessId;
		this.spaceId = spaceId;
		this.amenityId = amenityId;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public UUID getAmenityId() {
		return amenityId;
	}

}
