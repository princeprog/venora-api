package com.venora.api.platform.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SupportCaseRepository extends JpaRepository<SupportCase, UUID> {

	List<SupportCase> findByBusinessIdOrderByCreatedAtDesc(UUID businessId);

	List<SupportCase> findByBusinessIdAndAssignedAdminIdAndState(UUID businessId, UUID adminId, SupportCase.State state);

	List<SupportCase> findByStateOrderByCreatedAtDesc(SupportCase.State state);

}
