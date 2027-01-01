package com.venora.api.access.domain;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OwnershipTransferRepository extends JpaRepository<OwnershipTransfer, UUID> {

	Optional<OwnershipTransfer> findByInvitationId(UUID invitationId);

}
