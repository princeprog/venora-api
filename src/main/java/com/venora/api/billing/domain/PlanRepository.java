package com.venora.api.billing.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PlanRepository extends JpaRepository<SubscriptionPlan, UUID> {

	@Query("""
			select p from SubscriptionPlan p
			where p.code = :code and p.cycle = :cycle and p.available = true
			  and p.version = (select max(q.version) from SubscriptionPlan q where q.code = p.code and q.cycle = p.cycle and q.available = true)
			""")
	Optional<SubscriptionPlan> findCurrent(String code, String cycle);

	@Query("""
			select p from SubscriptionPlan p
			where p.available = true
			  and p.version = (select max(q.version) from SubscriptionPlan q where q.code = p.code and q.cycle = p.cycle and q.available = true)
			order by p.price
			""")
	List<SubscriptionPlan> findAllCurrent();

}
