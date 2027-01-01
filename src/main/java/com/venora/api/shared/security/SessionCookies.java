package com.venora.api.shared.security;

import java.time.Duration;
import java.time.Instant;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import com.venora.api.config.VenoraProperties;

/** HttpOnly, SameSite=Lax session cookie. Secure outside local development. */
@Component
public class SessionCookies {

	private final VenoraProperties.Session settings;

	SessionCookies(VenoraProperties properties) {
		this.settings = properties.session();
	}

	public String name() {
		return settings.cookieName();
	}

	public ResponseCookie issue(String token, Instant expiresAt, Instant now) {
		return base(token).maxAge(Duration.between(now, expiresAt)).build();
	}

	public ResponseCookie clear() {
		return base("").maxAge(0).build();
	}

	private ResponseCookie.ResponseCookieBuilder base(String value) {
		return ResponseCookie.from(settings.cookieName(), value)
			.httpOnly(true)
			.secure(settings.cookieSecure())
			.sameSite("Lax")
			.path("/");
	}

}
