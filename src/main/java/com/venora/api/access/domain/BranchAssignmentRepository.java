package com.venora.api.access.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface BranchAssignmentRepository extends JpaRepository<BranchAssignment, UUID> {

	List<BranchAssignment> findByMemberId(UUID memberId);

	List<BranchAssignment> findByMemberIdIn(Collection<UUID> memberIds);

	@Modifying
	@Query("delete from BranchAssignment a where a.memberId = :memberId")
	void deleteByMemberId(UUID memberId);

}
