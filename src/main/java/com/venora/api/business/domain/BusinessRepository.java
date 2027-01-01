package com.venora.api.business.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BusinessRepository extends JpaRepository<Business, UUID> {

	Optional<Business> findBySlug(String slug);

	boolean existsBySlug(String slug);

	@Query("""
			select b from Business b
			where :query is null or lower(b.name) like lower(concat('%', :query, '%')) or b.slug like lower(concat('%', :query, '%'))
			order by b.createdAt desc
			""")
	List<Business> search(String query);

}
