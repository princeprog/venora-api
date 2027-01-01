package com.venora.api.access.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RolePermissionRepository extends JpaRepository<RolePermission, UUID> {

	@Query("""
			select p.code from RolePermission rp join Permission p on p.id = rp.permissionId
			where rp.roleId = :roleId
			""")
	List<String> findCodes(UUID roleId);

	@Query("""
			select rp.roleId as roleId, p.code as code from RolePermission rp join Permission p on p.id = rp.permissionId
			where rp.roleId in :roleIds
			""")
	List<RoleCode> findCodes(Collection<UUID> roleIds);

	@Modifying
	@Query("delete from RolePermission rp where rp.roleId = :roleId")
	void deleteByRoleId(UUID roleId);

	interface RoleCode {

		UUID getRoleId();

		String getCode();

	}

}
