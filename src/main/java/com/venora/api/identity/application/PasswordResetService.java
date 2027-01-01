package com.venora.api.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.config.VenoraProperties;
import com.venora.api.identity.domain.PasswordCredential;
import com.venora.api.identity.domain.PasswordCredentialRepository;
import com.venora.api.identity.domain.PasswordReset;
import com.venora.api.identity.domain.PasswordResetRepository;
import com.venora.api.identity.domain.SessionRepository;
import com.venora.api.identity.domain.User;
import com.venora.api.identity.domain.UserRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.Tokens;

/**
 * Account recovery without email: the platform admin confirms who the person is and shares a one-time link.
 */
@Service
public class PasswordResetService {

	private final UserRepository users;

	private final PasswordResetRepository resets;

	private final PasswordCredentialRepository credentials;

	private final SessionRepository sessions;

	private final PasswordEncoder encoder;

	private final ActivityRecorder activity;

	private final VenoraProperties properties;

	private final Clock clock;

	PasswordResetService(UserRepository users, PasswordResetRepository resets, PasswordCredentialRepository credentials,
			SessionRepository sessions, PasswordEncoder encoder, ActivityRecorder activity, VenoraProperties properties,
			Clock clock) {
		this.users = users;
		this.resets = resets;
		this.credentials = credentials;
		this.sessions = sessions;
		this.encoder = encoder;
		this.activity = activity;
		this.properties = properties;
		this.clock = clock;
	}

	/** Returns the full link once. A new link replaces the open one. */
	@Transactional
	public IssuedReset issue(UUID adminId, UUID userId, String reason) {
		User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
		Instant now = Instant.now(clock);
		resets.findOpen(userId).ifPresent(r -> r.revoke(now));
		resets.flush();
		String token = Tokens.newToken();
		Instant expires = now.plus(properties.links().passwordResetTtl());
		PasswordReset reset = resets.save(new PasswordReset(userId, adminId, Tokens.digest(token), expires));
		activity.record(null, "password_reset.issued", "user", user.getId(), null, Map.of("resetId", reset.getId()),
				reason);
		return new IssuedReset(properties.web().baseUrl() + "/reset-password/" + token, expires);
	}

	@Transactional(readOnly = true)
	public ResetPreview preview(String token) {
		PasswordReset reset = usable(token);
		User user = users.findById(reset.getUserId()).orElseThrow(() -> ApiException.notFound("Account"));
		return new ResetPreview(user.getEmail(), reset.getExpiresAt());
	}

	/** Sets the new password, uses the link and signs out every session. */
	@Transactional
	public UUID complete(String token, String newPassword) {
		PasswordReset reset = usable(token);
		User user = users.findById(reset.getUserId()).orElseThrow(() -> ApiException.notFound("Account"));
		PasswordPolicy.check("password", newPassword, user.getEmail());
		Instant now = Instant.now(clock);
		String hash = encoder.encode(newPassword);
		credentials.findByUserId(user.getId())
			.ifPresentOrElse(c -> c.change(hash, now),
					() -> credentials.save(new PasswordCredential(user.getId(), hash, now)));
		reset.use(now);
		sessions.revokeAll(user.getId(), now);
		activity.record(new ActivityRecorder.Entry(null, user.getId(), null, "password_reset.completed", "user",
				user.getId(), null, null, null));
		return user.getId();
	}

	private PasswordReset usable(String token) {
		return resets.findByTokenDigest(Tokens.digest(token))
			.filter(r -> r.isUsable(Instant.now(clock)))
			.orElseThrow(() -> ApiException.unprocessable("link_invalid",
					"This reset link has expired or was already used. Ask the Venora team for a new one."));
	}

	public record IssuedReset(String link, Instant expiresAt) {
	}

	public record ResetPreview(String email, Instant expiresAt) {
	}

}
