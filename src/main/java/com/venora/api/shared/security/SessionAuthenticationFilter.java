package com.venora.api.shared.security;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Turns the session cookie into the signed-in person for this request. */
@Component
class SessionAuthenticationFilter extends OncePerRequestFilter {

	private final SessionCookies cookies;

	private final Function<String, Optional<VenoraPrincipal>> authenticator;

	SessionAuthenticationFilter(SessionCookies cookies, SessionAuthenticator authenticator) {
		this.cookies = cookies;
		this.authenticator = authenticator::authenticate;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String token = token(request);
		if (token != null) {
			authenticator.apply(token).ifPresentOrElse(principal -> {
				List<GrantedAuthority> authorities = new ArrayList<>();
				authorities.add(new SimpleGrantedAuthority("ROLE_USER"));
				if (principal.platformAdmin()) {
					authorities.add(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"));
				}
				var auth = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
				SecurityContextHolder.getContext().setAuthentication(auth);
			}, () -> response.addHeader("Set-Cookie", cookies.clear().toString()));
		}
		chain.doFilter(request, response);
	}

	private String token(HttpServletRequest request) {
		if (request.getCookies() == null) {
			return null;
		}
		for (Cookie cookie : request.getCookies()) {
			if (cookies.name().equals(cookie.getName()) && !cookie.getValue().isBlank()) {
				return cookie.getValue();
			}
		}
		return null;
	}

}
