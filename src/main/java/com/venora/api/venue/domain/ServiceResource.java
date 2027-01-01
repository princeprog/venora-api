package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** An eligible unit (racket, operator) for a rental or service. */
@Entity
@Table(schema = "venue", name = "service_resources")
public class ServiceResource extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID serviceId;

	@Column(nullable = false, updatable = false)
	private UUID resourceId;

	protected ServiceResource() {
	}

	public ServiceResource(UUID businessId, UUID serviceId, UUID resourceId) {
		this.businessId = businessId;
		this.serviceId = serviceId;
		this.resourceId = resourceId;
	}

	public UUID getServiceId() {
		return serviceId;
	}

	public UUID getResourceId() {
		return resourceId;
	}

}
