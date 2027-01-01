package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** A section a space needs. A full court maps to P1, P2 and P3. */
@Entity
@Table(schema = "venue", name = "space_resources")
public class SpaceResource extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID spaceId;

	@Column(nullable = false, updatable = false)
	private UUID resourceId;

	protected SpaceResource() {
	}

	public SpaceResource(UUID businessId, UUID spaceId, UUID resourceId) {
		this.businessId = businessId;
		this.spaceId = spaceId;
		this.resourceId = resourceId;
	}

	public UUID getSpaceId() {
		return spaceId;
	}

	public UUID getResourceId() {
		return resourceId;
	}

}
