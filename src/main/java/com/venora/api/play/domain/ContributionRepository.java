package com.venora.api.play.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ContributionRepository extends JpaRepository<Contribution, UUID> {

	Optional<Contribution> findByAttemptId(UUID attemptId);

	List<Contribution> findByShareIdInOrderByCreatedAt(Collection<UUID> shareIds);

	boolean existsByShareIdAndState(UUID shareId, Contribution.State state);

}
