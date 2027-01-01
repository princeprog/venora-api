package com.venora.api.access.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.access.application.InvitationService;
import com.venora.api.access.application.InvitationService.InvitationView;
import com.venora.api.access.application.InvitationService.IssuedInvitation;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Admin: invitations")
@RestController
class AdminInvitationController {

	private final InvitationService invitations;

	AdminInvitationController(InvitationService invitations) {
		this.invitations = invitations;
	}

	/** Link for the first owner of a pending business. Returned once; share it privately. */
	@PostMapping("/api/v1/admin/businesses/{businessId}/invites")
	@ResponseStatus(HttpStatus.CREATED)
	IssuedInvitation inviteOwner(@PathVariable UUID businessId, @Valid @RequestBody OwnerInviteRequest request) {
		return invitations.inviteFirstOwner(businessId, request.inviteeName(), request.email());
	}

	/** After verifying a transfer request: link for the successor. Ownership changes on approval. */
	@PostMapping("/api/v1/admin/businesses/{businessId}/ownership-transfers")
	@ResponseStatus(HttpStatus.CREATED)
	IssuedInvitation transfer(@PathVariable UUID businessId, @Valid @RequestBody TransferRequest request) {
		return invitations.startOwnershipTransfer(businessId, request.inviteeName(), request.email(), request.reason());
	}

	@GetMapping("/api/v1/admin/invitations")
	List<InvitationView> list(@RequestParam(required = false) UUID businessId,
			@RequestParam(defaultValue = "true") boolean openOnly) {
		return invitations.ownerInvitations(businessId, openOnly);
	}

	record OwnerInviteRequest(@NotBlank @Size(max = 120) String inviteeName, @Email @Size(max = 254) String email) {
	}

	record TransferRequest(@NotBlank @Size(max = 120) String inviteeName, @Email @Size(max = 254) String email,
			@NotBlank @Size(max = 500) String reason) {
	}

}
