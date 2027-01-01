package com.venora.api.business.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DemoRequestRepository extends JpaRepository<DemoRequest, UUID> {

	List<DemoRequest> findByStatusInOrderByCreatedAtDesc(List<DemoRequest.Status> statuses);

}
