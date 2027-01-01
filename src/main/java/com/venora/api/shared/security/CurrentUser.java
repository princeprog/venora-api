package com.venora.api.shared.security;

import java.util.Optional;
import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.venora.api.shared.error.ApiException;

import org.springframework.http.HttpStatus;

/** Reads the signed-in person from the security context. */
public final class CurrentUser {

	private CurrentUser() {
	}

	public static Optional<VenoraPrincipal> find() {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth != null && auth.getPrincipal() instanceof VenoraPrincipal principal) {
			return Optional.of(principal);
		}
		return Optional.empty();
	}

	public static VenoraPrincipal require() {
		return find().orElseThrow(
				() -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in to continue."));
	}

	public static UUID id() {
		return require().userId();
	}

	public static Optional<UUID> findId() {
		return find().map(VenoraPrincipal::userId);
	}

	public static VenoraPrincipal requirePlatformAdmin() {
		VenoraPrincipal principal = require();
		if (!principal.platformAdmin()) {
			throw ApiException.forbidden("Only the Venora platform team can do this.");
		}
		return principal;
	}

}
