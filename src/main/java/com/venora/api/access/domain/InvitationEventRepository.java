package com.venora.api.access.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InvitationEventRepository extends JpaRepository<InvitationEvent, UUID> {

	List<InvitationEvent> findByInvitationIdOrderByOccurredAt(UUID invitationId);

}
