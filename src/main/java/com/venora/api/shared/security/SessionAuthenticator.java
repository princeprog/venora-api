package com.venora.api.shared.security;

import java.util.Optional;

/** Implemented by the identity module, so the security filter does not depend on its internals. */
public interface SessionAuthenticator {

	Optional<VenoraPrincipal> authenticate(String token);

}
