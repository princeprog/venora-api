package com.venora.api.business.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BusinessRepository extends JpaRepository<Business, UUID> {

	Optional<Business> findBySlug(String slug);

	boolean existsBySlug(String slug);

	/**
	 * Businesses whose name or slug contains {@code query} (lower case), newest first; an empty query lists them all.
	 * Never pass null: PostgreSQL types a null parameter as bytea, and {@code lower(bytea)} does not exist.
	 */
	@Query("""
			select b from Business b
			where :query = '' or lower(b.name) like concat('%', :query, '%') or b.slug like concat('%', :query, '%')
			order by b.createdAt desc
			""")
	List<Business> search(String query);

}
