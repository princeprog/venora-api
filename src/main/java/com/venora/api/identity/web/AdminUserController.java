package com.venora.api.identity.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.identity.application.AccountService;
import com.venora.api.identity.application.AccountService.UserSummary;
import com.venora.api.identity.application.PasswordResetService;
import com.venora.api.identity.application.PasswordResetService.IssuedReset;
import com.venora.api.shared.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Admin: accounts")
@RestController
@RequestMapping("/api/v1/admin/users")
class AdminUserController {

	private final AccountService accounts;

	private final PasswordResetService resets;

	AdminUserController(AccountService accounts, PasswordResetService resets) {
		this.accounts = accounts;
		this.resets = resets;
	}

	@GetMapping
	List<UserSummary> search(@RequestParam @Size(min = 2, max = 100) String query) {
		return accounts.search(query);
	}

	/**
	 * Issue after confirming the person's identity outside Venora. Returns the full link once; share it privately.
	 */
	@PostMapping("/{userId}/password-resets")
	@ResponseStatus(HttpStatus.CREATED)
	IssuedReset issueReset(@PathVariable UUID userId, @Valid @RequestBody IssueResetRequest request) {
		return resets.issue(CurrentUser.requirePlatformAdmin().userId(), userId, request.reason());
	}

	record IssueResetRequest(@NotBlank @Size(max = 500) String reason) {
	}

}
