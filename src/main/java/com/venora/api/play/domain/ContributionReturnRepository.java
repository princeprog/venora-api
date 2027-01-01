package com.venora.api.play.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface ContributionReturnRepository extends JpaRepository<ContributionReturn, UUID> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from ContributionReturn r where r.id = :id")
	Optional<ContributionReturn> lockById(UUID id);

	List<ContributionReturn> findByContributionIdInOrderByCreatedAt(Collection<UUID> contributionIds);

	@Query("select count(r) > 0 from ContributionReturn r where r.contributionId = :contributionId "
			+ "and r.status <> com.venora.api.play.domain.ContributionReturn.Status.DECLINED")
	boolean existsLive(UUID contributionId);

	List<ContributionReturn> findByRefundIdIn(Collection<UUID> refundIds);

	List<ContributionReturn> findByBusinessIdAndStatusInOrderByCreatedAt(UUID businessId,
			Collection<ContributionReturn.Status> statuses);

	/** The game a return belongs to, read without loading the return, so a later lock sees fresh state. */
	@Query("""
			select p.gameId from ContributionReturn r, Contribution c, SplitShare s, GameParticipant p
			where r.id = :id and c.id = r.contributionId and s.id = c.shareId and p.id = s.participantId
			""")
	Optional<UUID> findGameId(UUID id);

}
