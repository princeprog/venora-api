package com.venora.api.identity.web;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.identity.application.AccountService;
import com.venora.api.identity.application.AccountService.UserSummary;
import com.venora.api.shared.security.CurrentUser;
import com.venora.api.shared.security.VenoraPrincipal;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Account")
@RestController
@RequestMapping("/api/v1/me")
class MeController {

	private final AccountService accounts;

	MeController(AccountService accounts) {
		this.accounts = accounts;
	}

	@GetMapping
	UserSummary me() {
		return accounts.summary(CurrentUser.id());
	}

	@PatchMapping
	UserSummary update(@Valid @RequestBody ProfileRequest request) {
		return accounts.updateProfile(CurrentUser.id(), request.name(), request.phone());
	}

	/** Keeps this session and signs out the others. */
	@PostMapping("/password")
	ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
		VenoraPrincipal me = CurrentUser.require();
		accounts.changePassword(me.userId(), me.sessionId(), request.currentPassword(), request.newPassword());
		return ResponseEntity.noContent().build();
	}

	record ProfileRequest(@NotBlank @Size(max = 120) String name, @Size(max = 40) String phone) {
	}

	record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank String newPassword) {
	}

}
