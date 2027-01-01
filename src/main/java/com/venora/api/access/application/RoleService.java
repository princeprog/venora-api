package com.venora.api.access.application;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.access.domain.Permission;
import com.venora.api.access.domain.PermissionRepository;
import com.venora.api.access.domain.Role;
import com.venora.api.access.domain.RolePermission;
import com.venora.api.access.domain.RolePermissionRepository;
import com.venora.api.access.domain.RoleRepository;
import com.venora.api.business.application.BusinessEvents.BusinessCreated;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;

/** Default roles follow the guide's matrix. Owners may add or edit manager and receptionist roles. */
@Service
public class RoleService {

	private final RoleRepository roles;

	private final PermissionRepository permissions;

	private final RolePermissionRepository rolePermissions;

	private final BusinessAccess access;

	private final ActivityRecorder activity;

	RoleService(RoleRepository roles, PermissionRepository permissions, RolePermissionRepository rolePermissions,
			BusinessAccess access, ActivityRecorder activity) {
		this.roles = roles;
		this.permissions = permissions;
		this.rolePermissions = rolePermissions;
		this.access = access;
		this.activity = activity;
	}

	@EventListener
	void seedDefaults(BusinessCreated event) {
		create(event.businessId(), "Owner", Role.Kind.OWNER, false, Permissions.ALL);
		create(event.businessId(), "Manager", Role.Kind.MANAGER, true, Permissions.MANAGER_DEFAULT);
		create(event.businessId(), "Receptionist", Role.Kind.RECEPTIONIST, true, Permissions.RECEPTIONIST_DEFAULT);
	}

	@Transactional(readOnly = true)
	public List<RoleView> list(UUID businessId) {
		access.require(businessId, Permissions.STAFF_MANAGE);
		List<Role> found = roles.findByBusinessIdOrderByName(businessId);
		Map<UUID, Set<String>> codes = codes(found.stream().map(Role::getId).toList());
		return found.stream().map(r -> RoleView.of(r, codes.getOrDefault(r.getId(), Set.of()))).toList();
	}

	@Transactional
	public RoleView createCustom(UUID businessId, String name, String kind, List<String> codes) {
		access.require(businessId, Permissions.STAFF_MANAGE);
		Role.Kind roleKind = switch (kind == null ? "" : kind) {
			case "manager" -> Role.Kind.MANAGER;
			case "receptionist" -> Role.Kind.RECEPTIONIST;
			default -> throw ApiException.invalidField("kind", "Choose manager or receptionist.");
		};
		if (roles.existsByBusinessIdAndNameIgnoreCase(businessId, name.strip())) {
			throw ApiException.invalidField("name", "Another role already has this name.");
		}
		validateCodes(codes);
		Role role = create(businessId, name, roleKind, true, codes);
		activity.record(businessId, "role.created", "role", role.getId(), null, Map.of("name", name, "permissions", codes),
				null);
		return RoleView.of(role, Set.copyOf(codes));
	}

	@Transactional
	public RoleView update(UUID businessId, UUID roleId, String name, List<String> codes) {
		access.require(businessId, Permissions.STAFF_MANAGE);
		Role role = roles.findByIdAndBusinessId(roleId, businessId).orElseThrow(() -> ApiException.notFound("Role"));
		if (!role.isEditable()) {
			throw ApiException.conflict("role_fixed", "The owner role cannot be changed.");
		}
		if (!role.getName().equalsIgnoreCase(name.strip()) && roles.existsByBusinessIdAndNameIgnoreCase(businessId, name.strip())) {
			throw ApiException.invalidField("name", "Another role already has this name.");
		}
		validateCodes(codes);
		Set<String> before = Set.copyOf(rolePermissions.findCodes(roleId));
		role.rename(name);
		rolePermissions.deleteByRoleId(roleId);
		rolePermissions.flush();
		grant(role, codes);
		activity.record(businessId, "role.updated", "role", roleId, Map.of("permissions", before),
				Map.of("name", name, "permissions", codes), null);
		return RoleView.of(role, Set.copyOf(codes));
	}

	/** For other services in this module. */
	@Transactional(readOnly = true)
	Role load(UUID businessId, UUID roleId) {
		return roles.findByIdAndBusinessId(roleId, businessId).orElseThrow(() -> ApiException.invalidField("roleId",
				"Choose a role of this business."));
	}

	@Transactional(readOnly = true)
	Role ownerRole(UUID businessId) {
		return roles.findByBusinessIdAndKindAndEditableFalse(businessId, Role.Kind.OWNER).orElseThrow();
	}

	Map<UUID, Set<String>> codes(Collection<UUID> roleIds) {
		Map<UUID, Set<String>> result = new java.util.HashMap<>();
		if (roleIds.isEmpty()) {
			return result;
		}
		rolePermissions.findCodes(roleIds)
			.forEach(rc -> result.computeIfAbsent(rc.getRoleId(), k -> new HashSet<>()).add(rc.getCode()));
		return result;
	}

	private Role create(UUID businessId, String name, Role.Kind kind, boolean editable, List<String> codes) {
		Role role = roles.saveAndFlush(new Role(businessId, name, kind, editable));
		grant(role, codes);
		return role;
	}

	private void grant(Role role, List<String> codes) {
		for (Permission permission : permissions.findByCodeIn(Set.copyOf(codes))) {
			rolePermissions.save(new RolePermission(role.getBusinessId(), role.getId(), permission.getId()));
		}
	}

	private static void validateCodes(List<String> codes) {
		if (codes == null || codes.isEmpty()) {
			throw ApiException.invalidField("permissions", "Choose at least one permission.");
		}
		for (String code : codes) {
			if (!Permissions.ALL.contains(code)) {
				throw ApiException.invalidField("permissions", "Unknown permission: " + code);
			}
			if (Permissions.OWNER_ONLY.contains(code)) {
				throw ApiException.invalidField("permissions", "Only the owner can manage staff and billing.");
			}
		}
	}

	public record RoleView(UUID id, String name, String kind, boolean editable, Set<String> permissions) {

		static RoleView of(Role r, Set<String> permissions) {
			return new RoleView(r.getId(), r.getName(), r.getKind().name().toLowerCase(), r.isEditable(),
					Set.copyOf(permissions));
		}

	}

}
