package com.venora.api.access.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InvitationBranchRepository extends JpaRepository<InvitationBranch, UUID> {

	List<InvitationBranch> findByInvitationId(UUID invitationId);

	List<InvitationBranch> findByInvitationIdIn(Collection<UUID> invitationIds);

}
