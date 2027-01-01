package com.venora.api.shared.security;

import java.util.UUID;

/** The signed-in person for the current request. */
public record VenoraPrincipal(UUID userId, UUID sessionId, String email, String name, boolean platformAdmin) {
}
