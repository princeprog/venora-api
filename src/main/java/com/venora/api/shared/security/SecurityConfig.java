package com.venora.api.shared.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfTokenRepository;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sessions are Venora's own cookie tokens, not servlet sessions. CSRF uses the cookie-to-header pattern for the web
 * app. Business-level permissions are checked in the services, because they depend on the business in the request.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

	/** Reachable without signing in. Everything else needs a session. */
	static final String[] PUBLIC_GET = { "/api/v1/venues/**", "/api/v1/spaces/*/availability", "/api/v1/auth/**",
			"/api/v1/invitations/preview", "/api/v1/checkout/**", "/api/v1/booking-links/**", "/api/v1/files/public/**",
			"/api/v1/play/games", "/api/v1/play/games/*", "/api/v1/shares/**", "/api/v1/plans",
			"/api/v1/space-images/*", "/api/v1/quotes/*", "/api/v1/waitlist-entries/*", "/api/v1/waitlist-offers/*" };

	static final String[] PUBLIC_POST = { "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/password-resets/*",
			"/api/v1/demo-requests", "/api/v1/quotes", "/api/v1/holds", "/api/v1/checkout/**", "/api/v1/booking-links/**",
			"/api/v1/waitlist-entries", "/api/v1/waitlist-entries/*/leave", "/api/v1/waitlist-offers/**",
			"/api/v1/series", "/api/v1/series/preview", "/api/v1/shares/**",
			"/api/v1/contact-checks", "/api/v1/contact-checks/*/verify" };

	/** The XSRF-TOKEN cookie, readable by the web app's scripts. Sign-in and sign-out replace it. */
	@Bean
	CsrfTokenRepository csrfTokens() {
		return CookieCsrfTokenRepository.withHttpOnlyFalse();
	}

	@Bean
	SecurityFilterChain apiSecurity(HttpSecurity http, SessionAuthenticationFilter sessions, JsonMapper json,
			CsrfTokenRepository csrfTokens) throws Exception {
		// No servlet sessions: every request signs in from Venora's session cookie and the context lives only for
		// the request. Servlet session management stays off, because it would treat each request as a new sign-in
		// and replace the CSRF token, so two changes sent together could fail. AuthController replaces the token
		// when a session starts or ends.
		http.sessionManagement(s -> s.disable())
			.securityContext(c -> c.securityContextRepository(new RequestAttributeSecurityContextRepository()))
			.csrf(csrf -> csrf.spa().csrfTokenRepository(csrfTokens))
			.httpBasic(b -> b.disable())
			.formLogin(f -> f.disable())
			.logout(l -> l.disable())
			.requestCache(c -> c.disable())
			.addFilterBefore(sessions, AnonymousAuthenticationFilter.class)
			.exceptionHandling(e -> e
				.authenticationEntryPoint((request, response, ex) -> write(response, json, HttpStatus.UNAUTHORIZED,
						"unauthenticated", "Sign in to continue."))
				.accessDeniedHandler((request, response, ex) -> {
					if (ex instanceof CsrfException) {
						write(response, json, HttpStatus.FORBIDDEN, "csrf_invalid",
								"Your session token is missing or stale. Refresh the page and try again.");
					}
					else {
						write(response, json, HttpStatus.FORBIDDEN, "forbidden", "You do not have access to this.");
					}
				}))
			.authorizeHttpRequests(a -> a.requestMatchers("/actuator/health/**", "/v3/api-docs/**", "/swagger-ui/**",
					"/swagger-ui.html", "/error")
				.permitAll()
				.requestMatchers(HttpMethod.GET, PUBLIC_GET)
				.permitAll()
				.requestMatchers(HttpMethod.POST, PUBLIC_POST)
				.permitAll()
				.requestMatchers("/api/v1/admin/**")
				.hasRole("PLATFORM_ADMIN")
				.anyRequest()
				.authenticated());
		return http.build();
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	private static void write(HttpServletResponse response, JsonMapper json, HttpStatus status, String code,
			String detail) throws java.io.IOException {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setProperty("code", code);
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		json.writeValue(response.getOutputStream(), problem);
	}

}
