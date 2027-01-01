package com.venora.api.billing.domain;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionLineRepository extends JpaRepository<SubscriptionLine, UUID> {

	List<SubscriptionLine> findByInvoiceIdIn(Collection<UUID> invoiceIds);

}
