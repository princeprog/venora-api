package com.venora.api.access.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.EnumeratedValue;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A set of permissions inside one business. The owner role is fixed; others can be edited. */
@Entity
@Table(schema = "access", name = "roles")
public class Role extends BaseEntity {

	public enum Kind {

		OWNER, MANAGER, RECEPTIONIST;

		@EnumeratedValue
		private final String value = name().toLowerCase();

	}

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, updatable = false)
	private Kind kind;

	@Column(nullable = false)
	private boolean editable;

	protected Role() {
	}

	public Role(UUID businessId, String name, Kind kind, boolean editable) {
		this.businessId = businessId;
		this.name = name.strip();
		this.kind = kind;
		this.editable = editable;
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

	public Kind getKind() {
		return kind;
	}

	public boolean isEditable() {
		return editable;
	}

}
