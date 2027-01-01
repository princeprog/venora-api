package com.venora.api.identity.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UserRepository extends JpaRepository<User, UUID> {

	@Query("select u from User u where lower(u.email) = lower(:email)")
	Optional<User> findByEmail(String email);

	boolean existsByPlatformAdminTrue();

	@Query("""
			select u from User u
			where lower(u.email) like lower(concat('%', :query, '%')) or lower(u.name) like lower(concat('%', :query, '%'))
			order by u.name
			""")
	List<User> search(String query, Pageable pageable);

}
