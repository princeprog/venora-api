package com.venora.api.access.domain;

import java.util.UUID;

import com.venora.api.shared.persistence.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(schema = "access", name = "role_permissions")
public class RolePermission extends BaseEntity {

	@Column(nullable = false, updatable = false)
	private UUID businessId;

	@Column(nullable = false, updatable = false)
	private UUID roleId;

	@Column(nullable = false, updatable = false)
	private UUID permissionId;

	protected RolePermission() {
	}

	public RolePermission(UUID businessId, UUID roleId, UUID permissionId) {
		this.businessId = businessId;
		this.roleId = roleId;
		this.permissionId = permissionId;
	}

	public UUID getRoleId() {
		return roleId;
	}

	public UUID getPermissionId() {
		return permissionId;
	}

}
