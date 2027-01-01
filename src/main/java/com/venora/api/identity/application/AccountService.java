package com.venora.api.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.identity.domain.PasswordCredential;
import com.venora.api.identity.domain.PasswordCredentialRepository;
import com.venora.api.identity.domain.SessionRepository;
import com.venora.api.identity.domain.User;
import com.venora.api.identity.domain.UserRepository;
import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.shared.error.ApiException;

/** Creating and maintaining accounts. Other modules read people through {@link #summary(UUID)}. */
@Service
public class AccountService {

	private final UserRepository users;

	private final PasswordCredentialRepository credentials;

	private final SessionRepository sessions;

	private final PasswordEncoder encoder;

	private final ActivityRecorder activity;

	private final Clock clock;

	AccountService(UserRepository users, PasswordCredentialRepository credentials, SessionRepository sessions,
			PasswordEncoder encoder, ActivityRecorder activity, Clock clock) {
		this.users = users;
		this.credentials = credentials;
		this.sessions = sessions;
		this.encoder = encoder;
		this.activity = activity;
		this.clock = clock;
	}

	@Transactional
	public UserSummary register(String email, String name, String password) {
		String normalized = email.strip();
		PasswordPolicy.check("password", password, normalized);
		if (users.findByEmail(normalized).isPresent()) {
			throw ApiException.conflict("email_taken", "An account with this email already exists. Sign in instead.");
		}
		User user = users.saveAndFlush(new User(normalized, name, false));
		credentials.save(new PasswordCredential(user.getId(), encoder.encode(password), Instant.now(clock)));
		return UserSummary.of(user);
	}

	/** Used once at startup to create the first platform admin. */
	@Transactional
	public Optional<UserSummary> createPlatformAdminIfNone(String email, String name, String password) {
		if (users.existsByPlatformAdminTrue()) {
			return Optional.empty();
		}
		PasswordPolicy.check("adminPassword", password, email);
		User user = users.saveAndFlush(new User(email, name, true));
		credentials.save(new PasswordCredential(user.getId(), encoder.encode(password), Instant.now(clock)));
		activity.record(null, "platform_admin.created", "user", user.getId(), null, Map.of("email", user.getEmail()),
				"Startup bootstrap");
		return Optional.of(UserSummary.of(user));
	}

	@Transactional
	public UserSummary updateProfile(UUID userId, String name, String phone) {
		User user = load(userId);
		user.updateProfile(name, phone);
		return UserSummary.of(user);
	}

	@Transactional
	public void changePassword(UUID userId, UUID currentSession, String currentPassword, String newPassword) {
		User user = load(userId);
		PasswordCredential credential = credentials.findByUserId(userId)
			.orElseThrow(() -> ApiException.invalidField("currentPassword", "The current password is incorrect."));
		if (!encoder.matches(currentPassword, credential.getPasswordHash())) {
			throw ApiException.invalidField("currentPassword", "The current password is incorrect.");
		}
		PasswordPolicy.check("newPassword", newPassword, user.getEmail());
		Instant now = Instant.now(clock);
		credential.change(encoder.encode(newPassword), now);
		sessions.revokeOthers(userId, currentSession, now);
		activity.record(null, "password.changed", "user", userId, null, null, null);
	}

	@Transactional(readOnly = true)
	public UserSummary summary(UUID userId) {
		return UserSummary.of(load(userId));
	}

	@Transactional(readOnly = true)
	public Optional<UserSummary> findByEmail(String email) {
		return users.findByEmail(email).map(UserSummary::of);
	}

	@Transactional(readOnly = true)
	public Map<UUID, UserSummary> summaries(java.util.Collection<UUID> ids) {
		Map<UUID, UserSummary> result = new java.util.HashMap<>();
		users.findAllById(ids).forEach(u -> result.put(u.getId(), UserSummary.of(u)));
		return result;
	}

	@Transactional(readOnly = true)
	public List<UserSummary> search(String query) {
		return users.search(query.strip(), PageRequest.of(0, 25)).stream().map(UserSummary::of).toList();
	}

	private User load(UUID userId) {
		return users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
	}

	public record UserSummary(UUID id, String email, String name, String phone, boolean platformAdmin, boolean active) {

		static UserSummary of(User user) {
			return new UserSummary(user.getId(), user.getEmail(), user.getName(), user.getPhone(), user.isPlatformAdmin(),
					user.isActive());
		}

	}

}
