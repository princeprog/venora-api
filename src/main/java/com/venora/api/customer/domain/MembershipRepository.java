package com.venora.api.customer.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {

	List<Membership> findByBusinessIdAndCustomerIdInOrderByValidFromDesc(UUID businessId, Collection<UUID> customerIds);

	Optional<Membership> findByIdAndBusinessId(UUID id, UUID businessId);

	@Query("select m from Membership m where m.businessId = :businessId and (:state is null or m.state = :state) order by m.validFrom desc, m.id desc")
	List<Membership> list(UUID businessId, Membership.State state);

}
