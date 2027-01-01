package com.venora.api.messaging.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

	boolean existsByEventIdAndTemplateAndDestination(UUID eventId, String template, String destination);

	boolean existsByEventIdAndState(UUID eventId, Notification.State state);

	/** Due messages, locked and skipped if another worker has them. */
	@Query(value = """
			select * from messaging.notifications
			where state = 'pending' and send_after <= :now
			order by send_after limit 50
			for update skip locked
			""", nativeQuery = true)
	List<Notification> lockDue(Instant now);

	List<Notification> findByBusinessIdOrderByCreatedAtDesc(UUID businessId, Limit limit);

	List<Notification> findByBusinessIdAndStateOrderByCreatedAtDesc(UUID businessId, Notification.State state,
			Limit limit);

	List<Notification> findAllByOrderByCreatedAtDesc(Limit limit);

	List<Notification> findByStateOrderByCreatedAtDesc(Notification.State state, Limit limit);

	List<Notification> findByReservationIdOrderByCreatedAt(UUID reservationId);

}
