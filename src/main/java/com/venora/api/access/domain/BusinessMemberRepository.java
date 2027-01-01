package com.venora.api.access.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BusinessMemberRepository extends JpaRepository<BusinessMember, UUID> {

	Optional<BusinessMember> findByBusinessIdAndUserId(UUID businessId, UUID userId);

	Optional<BusinessMember> findByIdAndBusinessId(UUID id, UUID businessId);

	List<BusinessMember> findByUserIdAndStatus(UUID userId, BusinessMember.Status status);

	List<BusinessMember> findByBusinessIdOrderByJoinedAt(UUID businessId);

	@Query("""
			select count(m) from BusinessMember m join Role r on r.id = m.roleId
			where m.businessId = :businessId and m.status = 'active' and r.kind <> 'owner'
			""")
	long countActiveStaff(UUID businessId);

	@Query("""
			select m from BusinessMember m join Role r on r.id = m.roleId
			where m.businessId = :businessId and m.status = 'active' and r.kind = 'owner'
			""")
	List<BusinessMember> findActiveOwners(UUID businessId);

}
