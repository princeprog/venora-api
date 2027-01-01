package com.venora.api.booking.domain;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface QuoteLineRepository extends JpaRepository<QuoteLine, UUID> {

	List<QuoteLine> findByQuoteIdOrderBySortOrder(UUID quoteId);

}
