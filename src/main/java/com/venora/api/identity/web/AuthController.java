package com.venora.api.identity.web;

import java.time.Clock;
import java.time.Instant;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.identity.application.AccountService;
import com.venora.api.identity.application.AccountService.UserSummary;
import com.venora.api.identity.application.AuthService;
import com.venora.api.identity.application.AuthService.SignedIn;
import com.venora.api.identity.application.PasswordResetService;
import com.venora.api.identity.application.PasswordResetService.ResetPreview;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.SessionCookies;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Auth")
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

	private final AccountService accounts;

	private final AuthService auth;

	private final PasswordResetService resets;

	private final SessionCookies cookies;

	private final CsrfTokenRepository csrfTokens;

	private final Clock clock;

	AuthController(AccountService accounts, AuthService auth, PasswordResetService resets, SessionCookies cookies,
			CsrfTokenRepository csrfTokens, Clock clock) {
		this.accounts = accounts;
		this.auth = auth;
		this.resets = resets;
		this.cookies = cookies;
		this.csrfTokens = csrfTokens;
		this.clock = clock;
	}

	/** Sets the XSRF-TOKEN cookie. The web app calls this once before its first change. */
	@GetMapping("/csrf")
	CsrfResponse csrf(CsrfToken token) {
		return new CsrfResponse(token.getHeaderName(), token.getToken());
	}

	/** Creates an account and signs it in. An account alone grants no business access. */
	@PostMapping("/register")
	ResponseEntity<UserSummary> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest http,
			HttpServletResponse response) {
		UserSummary user = accounts.register(request.email(), request.name(), request.password());
		return signedIn(auth.startSession(user.id()), HttpStatus.CREATED, http, response);
	}

	@PostMapping("/login")
	ResponseEntity<UserSummary> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http,
			HttpServletResponse response) {
		return signedIn(auth.login(request.email(), request.password(), http.getRemoteAddr()), HttpStatus.OK, http,
				response);
	}

	@PostMapping("/logout")
	ResponseEntity<Void> logout(HttpServletRequest http, HttpServletResponse response) {
		CurrentUser.find().ifPresent(p -> auth.logout(p.sessionId()));
		csrfTokens.saveToken(null, http, response);
		return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.clear().toString()).build();
	}

	@GetMapping("/password-resets/{token}")
	ResetPreview previewReset(@PathVariable String token) {
		return resets.preview(token);
	}

	/** Sets a new password from an admin-issued link, signs out everywhere, then signs in here. */
	@PostMapping("/password-resets/{token}")
	ResponseEntity<UserSummary> completeReset(@PathVariable String token,
			@Valid @RequestBody CompleteResetRequest request, HttpServletRequest http, HttpServletResponse response) {
		var userId = resets.complete(token, request.password());
		return signedIn(auth.startSession(userId), HttpStatus.OK, http, response);
	}

	/**
	 * Starts the session cookie and drops the CSRF token used before signing in, so a token planted earlier cannot
	 * be used with the new session. The web app fetches a new one before its next change.
	 */
	private ResponseEntity<UserSummary> signedIn(SignedIn signedIn, HttpStatus status, HttpServletRequest http,
			HttpServletResponse response) {
		csrfTokens.saveToken(null, http, response);
		return ResponseEntity.status(status)
			.header(HttpHeaders.SET_COOKIE, cookies.issue(signedIn.token(), signedIn.expiresAt(), Instant.now(clock)).toString())
			.body(signedIn.user());
	}

	record CsrfResponse(String headerName, String token) {
	}

	record RegisterRequest(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 120) String name,
			@NotBlank String password) {
	}

	record LoginRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 200) String password) {
	}

	record CompleteResetRequest(@NotBlank String password) {
	}

}
