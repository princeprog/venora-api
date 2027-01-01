package com.venora.api.messaging.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.venora.api.messaging.domain.DeliveryAttempt;
import com.venora.api.messaging.domain.DeliveryAttemptRepository;
import com.venora.api.messaging.domain.Notification;
import com.venora.api.messaging.domain.NotificationRepository;
import com.venora.api.platform.application.Outbox;

/**
 * Sends due notifications through the channel and records each try. Failures retry with backoff. The text is
 * rendered again from the event, so the guest gets their private link; once every message for the event is done, the
 * link is removed from the stored event.
 */
@Component
public class NotificationSender {

	private static final Logger log = LoggerFactory.getLogger(NotificationSender.class);

	private final NotificationRepository notifications;

	private final DeliveryAttemptRepository attempts;

	private final MessageChannel channel;

	private final Outbox outbox;

	private final TransactionTemplate tx;

	private final Clock clock;

	NotificationSender(NotificationRepository notifications, DeliveryAttemptRepository attempts,
			MessageChannel channel, Outbox outbox, PlatformTransactionManager transactions, Clock clock) {
		this.notifications = notifications;
		this.attempts = attempts;
		this.channel = channel;
		this.outbox = outbox;
		this.tx = new TransactionTemplate(transactions);
		this.clock = clock;
	}

	@Scheduled(fixedDelayString = "PT5S", initialDelayString = "PT12S")
	public void run() {
		sendDue();
	}

	/** Sends what is due now and returns how many were tried. */
	public int sendDue() {
		Integer tried = tx.execute(status -> {
			Instant now = clock.instant();
			List<Notification> due = notifications.lockDue(now);
			due.forEach(n -> deliver(n, now));
			return due.size();
		});
		return tried == null ? 0 : tried;
	}

	private void deliver(Notification n, Instant now) {
		Map<String, Object> payload = outbox.payload(n.getEventId()).orElse(null);
		Templates.Rendered message = payload == null ? new Templates.Rendered(n.getSubject(), n.getBody())
				: Templates.render(n.getTemplate(), payload);
		int attemptNo = n.getAttempts() + 1;
		try {
			String ref = channel.send(new MessageChannel.Outgoing(n.getChannel().value(), n.getDestination(),
					message.subject(), message.body()));
			n.sent(now);
			attempts.save(DeliveryAttempt.sent(n, attemptNo, ref, now));
		}
		catch (RuntimeException ex) {
			log.warn("Message {} failed: {}", n.getId(), ex.getMessage());
			n.failed(now);
			attempts.save(DeliveryAttempt.failed(n, attemptNo, String.valueOf(ex.getMessage())));
		}
		if (n.getState() != Notification.State.PENDING
				&& !notifications.existsByEventIdAndState(n.getEventId(), Notification.State.PENDING)) {
			outbox.scrub(n.getEventId(), "link");
		}
	}

}
