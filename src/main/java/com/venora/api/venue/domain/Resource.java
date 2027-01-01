package com.venora.api.venue.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A physical section, a piece of equipment or a person that bookings reserve. */
@Entity
@Table(schema = "venue", name = "resources")
public class Resource extends BaseEntity {

	public enum Kind {

		SECTION, EQUIPMENT, STAFF;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	public enum Status {

		ACTIVE, INACTIVE;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID branchId;

	private UUID memberId;

	@Column(nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Kind kind;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private Status status = Status.ACTIVE;

	protected Resource() {
	}

	public Resource(UUID businessId, UUID branchId, String name, Kind kind, UUID memberId) {
		this.businessId = businessId;
		this.branchId = branchId;
		this.name = name.strip();
		this.kind = kind;
		this.memberId = memberId;
	}

	public void rename(String name) {
		this.name = name.strip();
	}

	public void changeStatus(Status status) {
		this.status = status;
	}

	public UUID getBusinessId() {
		return businessId;
	}

	public UUID getBranchId() {
		return branchId;
	}

	public UUID getMemberId() {
		return memberId;
	}

	public String getName() {
		return name;
	}

	public Kind getKind() {
		return kind;
	}

	public Status getStatus() {
		return status;
	}

}
