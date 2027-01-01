package com.venora.api.access.domain;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Seeded by migration. Codes are listed in {@code Permissions}. */
@Entity
@Table(schema = "access", name = "permissions")
public class Permission extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private String code;

	@Column(nullable = false)
	private String label;

	protected Permission() {
	}

	public String getCode() {
		return code;
	}

	public String getLabel() {
		return label;
	}

}
