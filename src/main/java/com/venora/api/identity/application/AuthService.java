package com.venora.api.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.config.VenoraProperties;
import com.venora.api.identity.application.AccountService.UserSummary;
import com.venora.api.identity.domain.PasswordCredential;
import com.venora.api.identity.domain.PasswordCredentialRepository;
import com.venora.api.identity.domain.Session;
import com.venora.api.identity.domain.SessionRepository;
import com.venora.api.identity.domain.User;
import com.venora.api.identity.domain.UserRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.Tokens;
import com.venora.api.shared.security.VenoraPrincipal;

/** Email and password sign-in with server-side sessions. */
@Service
public class AuthService implements com.venora.api.shared.security.SessionAuthenticator {

	/** Checked when the email is unknown so both paths take about as long. */
	private final String dummyHash;

	private final UserRepository users;

	private final PasswordCredentialRepository credentials;

	private final SessionRepository sessions;

	private final PasswordEncoder encoder;

	private final LoginThrottle throttle;

	private final VenoraProperties.Session settings;

	private final Clock clock;

	AuthService(UserRepository users, PasswordCredentialRepository credentials, SessionRepository sessions,
			PasswordEncoder encoder, LoginThrottle throttle, VenoraProperties properties, Clock clock) {
		this.users = users;
		this.credentials = credentials;
		this.sessions = sessions;
		this.encoder = encoder;
		this.throttle = throttle;
		this.settings = properties.session();
		this.clock = clock;
		this.dummyHash = encoder.encode(Tokens.newToken());
	}

	@Transactional
	public SignedIn login(String email, String password, String address) {
		throttle.check(email, address);
		Optional<User> found = users.findByEmail(email.strip());
		Optional<PasswordCredential> credential = found.flatMap(u -> credentials.findByUserId(u.getId()));
		boolean matches = encoder.matches(password, credential.map(PasswordCredential::getPasswordHash).orElse(dummyHash));
		if (!matches || found.isEmpty() || credential.isEmpty()) {
			throttle.recordFailure(email, address);
			throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "The email or password is incorrect.");
		}
		User user = found.get();
		if (!user.isActive()) {
			throw ApiException.forbidden("This account is disabled. Contact the Venora team.");
		}
		throttle.recordSuccess(email);
		return startSession(user);
	}

	/** Signs in a person who just created an account or reset their password. */
	@Transactional
	public SignedIn startSession(UUID userId) {
		return startSession(users.findById(userId).orElseThrow(() -> ApiException.notFound("Account")));
	}

	private SignedIn startSession(User user) {
		String token = Tokens.newToken();
		Session session = sessions.save(new Session(user.getId(), Tokens.digest(token), Instant.now(clock), settings.ttl()));
		return new SignedIn(token, session.getExpiresAt(), UserSummary.of(user));
	}

	@Transactional
	public void logout(UUID sessionId) {
		sessions.findById(sessionId).ifPresent(s -> s.revoke(Instant.now(clock)));
	}

	/** Resolves a cookie token to the signed-in person, or empty when it is unknown, expired or revoked. */
	@Override
	@Transactional
	public Optional<VenoraPrincipal> authenticate(String token) {
		Instant now = Instant.now(clock);
		return sessions.findByTokenDigest(Tokens.digest(token))
			.filter(s -> s.isUsable(now, settings.idleTimeout()))
			.flatMap(session -> users.findById(session.getUserId()).filter(User::isActive).map(user -> {
				session.touch(now);
				return new VenoraPrincipal(user.getId(), session.getId(), user.getEmail(), user.getName(),
						user.isPlatformAdmin());
			}));
	}

	public record SignedIn(String token, Instant expiresAt, UserSummary user) {
	}

}
