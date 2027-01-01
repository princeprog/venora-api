package com.venora.api.booking.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.booking.domain.ContactCheck;
import com.venora.api.booking.domain.ContactCheckRepository;
import com.venora.api.business.application.BusinessService.BusinessView;
import com.venora.api.customer.application.Contacts;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.Tokens;
import com.venora.api.shared.ratelimit.RateLimiter;
import com.venora.api.venue.application.PublicVenueService;

/**
 * Proves a guest controls an email or phone before a hold. Codes last 10 minutes and allow 5 tries; only a digest is
 * stored.
 */
@Service
public class ContactCheckService {

	static final Duration CODE_TTL = Duration.ofMinutes(10);

	/** How long after verifying the guest may use the check for a hold. */
	static final Duration USE_WITHIN = Duration.ofMinutes(30);

	private final ContactCheckRepository checks;

	private final PublicVenueService venues;

	private final ContactCodeSender sender;

	private final RateLimiter limiter;

	private final Clock clock;

	ContactCheckService(ContactCheckRepository checks, PublicVenueService venues, ContactCodeSender sender,
			RateLimiter limiter, Clock clock) {
		this.checks = checks;
		this.venues = venues;
		this.sender = sender;
		this.limiter = limiter;
		this.clock = clock;
	}

	@Transactional
	public CheckStarted start(String slug, String channel, String destination, String clientAddress) {
		BusinessView business = venues.publishedBusiness(slug);
		ContactCheck.Channel kind = switch (channel == null ? "" : channel) {
			case "email" -> ContactCheck.Channel.EMAIL;
			case "phone" -> ContactCheck.Channel.PHONE;
			default -> throw ApiException.invalidField("channel", "Choose email or phone.");
		};
		String normalized = kind == ContactCheck.Channel.EMAIL ? Contacts.email(destination, "destination")
				: Contacts.phone(destination, "destination");
		if (normalized == null) {
			throw ApiException.invalidField("destination", "Enter where to send the code.");
		}
		limiter.check("contact:" + business.id() + ":" + normalized, 5, Duration.ofHours(1));
		limiter.check("contact-ip:" + clientAddress, 30, Duration.ofHours(1));
		return issue(business.id(), business.name(), null, kind, normalized, ContactCheck.Purpose.BOOKING, true);
	}

	/**
	 * Saves a check and sends its code. With {@code send} false nobody receives the code, so the check can never be
	 * verified; callers use this to answer the same way whether or not a booking matched.
	 */
	@Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
	CheckStarted issue(UUID businessId, String businessName, UUID customerId, ContactCheck.Channel channel,
			String destination, ContactCheck.Purpose purpose, boolean send) {
		String code = Tokens.newNumericCode(6);
		Instant expiresAt = clock.instant().plus(CODE_TTL);
		String stored = send ? code : Tokens.newToken();
		ContactCheck check = checks.save(new ContactCheck(businessId, customerId, channel, destination, purpose,
				digest(businessId, destination, stored), expiresAt));
		String channelName = channel == ContactCheck.Channel.EMAIL ? "email" : "phone";
		if (send) {
			sender.send(new ContactCodeSender.CodeMessage(businessName, channelName, destination, code, expiresAt));
		}
		return new CheckStarted(check.getId(), channelName, Contacts.mask(destination), expiresAt);
	}

	/** Wrong codes are counted even though the request fails, so the transaction commits on rejection. */
	@Transactional(noRollbackFor = ApiException.class)
	public CheckVerified verify(UUID checkId, String code) {
		ContactCheck check = checks.lockById(checkId).orElseThrow(() -> ApiException.notFound("Code request"));
		Instant now = clock.instant();
		if (check.getState() == ContactCheck.State.VERIFIED) {
			return new CheckVerified(check.getId(), true, Contacts.mask(check.getDestination()));
		}
		if (check.getState() == ContactCheck.State.FAILED) {
			throw ApiException.conflict("check_failed", "Too many wrong codes. Ask for a new code.");
		}
		if (check.isExpired(now)) {
			throw ApiException.conflict("code_expired", "This code has expired. Ask for a new code.");
		}
		String given = code == null ? "" : code.strip();
		if (!check.attempt(digest(check.getBusinessId(), check.getDestination(), given), now)) {
			if (check.getState() == ContactCheck.State.FAILED) {
				throw ApiException.conflict("check_failed", "Too many wrong codes. Ask for a new code.");
			}
			int left = ContactCheck.MAX_ATTEMPTS - check.getAttempts();
			throw ApiException.invalidField("code",
					"That code is not right. " + left + (left == 1 ? " try" : " tries") + " left.");
		}
		return new CheckVerified(check.getId(), true, Contacts.mask(check.getDestination()));
	}

	/** A verified, unused check of this business, locked for the hold that will use it. */
	@Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
	ContactCheck requireUsable(UUID checkId, UUID businessId, ContactCheck.Purpose purpose) {
		ContactCheck check = checks.lockById(checkId)
			.filter(c -> (businessId == null || c.getBusinessId().equals(businessId)) && c.getPurpose() == purpose)
			.orElseThrow(() -> ApiException.conflict("contact_not_verified", "Verify your email or phone first."));
		Instant now = clock.instant();
		if (check.getState() != ContactCheck.State.VERIFIED || check.getUsedAt() != null
				|| check.getVerifiedAt().plus(USE_WITHIN).isBefore(now)) {
			throw ApiException.conflict("contact_not_verified", "Verify your email or phone again to continue.");
		}
		return check;
	}

	private static String digest(UUID businessId, String destination, String code) {
		return Tokens.digest(businessId + "|" + destination + "|" + code);
	}

	public record CheckStarted(UUID id, String channel, String destination, Instant expiresAt) {
	}

	public record CheckVerified(UUID id, boolean verified, String destination) {
	}

}
