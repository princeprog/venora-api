package com.venora.api.access.domain;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface InvitationRepository extends JpaRepository<Invitation, UUID> {

	Optional<Invitation> findByTokenDigest(String tokenDigest);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from Invitation i where i.id = :id")
	Optional<Invitation> lockById(UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select i from Invitation i where i.tokenDigest = :digest")
	Optional<Invitation> lockByTokenDigest(String digest);

	List<Invitation> findByBusinessIdAndPurposeInOrderBySentAtDesc(UUID businessId,
			Collection<Invitation.Purpose> purposes);

	List<Invitation> findByPurposeInAndStatusInOrderBySentAtDesc(Collection<Invitation.Purpose> purposes,
			Collection<Invitation.Status> statuses);

	@Query("select i from Invitation i where i.status = 'pending' and i.expiresAt <= :now")
	List<Invitation> findLinksToExpire(Instant now);

	@Query("""
			select i from Invitation i
			where i.businessId = :businessId and i.purpose in ('first_owner', 'ownership_transfer')
			  and i.status in ('pending', 'awaiting_approval')
			""")
	Optional<Invitation> findOpenOwnerInvitation(UUID businessId);

}
