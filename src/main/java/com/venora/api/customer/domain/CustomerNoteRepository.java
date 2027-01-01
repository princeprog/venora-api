package com.venora.api.customer.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomerNoteRepository extends JpaRepository<CustomerNote, UUID> {

	List<CustomerNote> findByBusinessIdAndCustomerIdInOrderByRecordedAtDesc(UUID businessId, Collection<UUID> customerIds);

}
