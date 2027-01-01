package com.venora.api.access.web;

import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.access.application.InvitationService;
import com.venora.api.access.application.InvitationService.InvitationEventView;
import com.venora.api.access.application.InvitationService.InvitationPreview;
import com.venora.api.access.application.InvitationService.InvitationView;
import com.venora.api.access.application.InvitationService.IssuedInvitation;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Tag(name = "Invitations")
@RestController
@RequestMapping("/api/v1/invitations")
class InvitationController {

	private final InvitationService invitations;

	InvitationController(InvitationService invitations) {
		this.invitations = invitations;
	}

	/** Business, role, branches and expiry for the invitation page. No sign-in needed. */
	@GetMapping("/preview")
	InvitationPreview preview(@RequestParam @NotBlank String token) {
		return invitations.preview(token);
	}

	/** Claims the link for the signed-in person. Returns the waiting request, not access. */
	@PostMapping("/accept")
	InvitationView accept(@Valid @RequestBody AcceptRequest request) {
		return invitations.accept(request.token());
	}

	@PostMapping("/{id}/approve")
	InvitationView approve(@PathVariable UUID id) {
		return invitations.approve(id);
	}

	@PostMapping("/{id}/reject")
	InvitationView reject(@PathVariable UUID id, @Valid @RequestBody ReasonRequest request) {
		return invitations.reject(id, request.reason());
	}

	/** Returns a new link that replaces the unused one. Nothing is sent. */
	@PostMapping("/{id}/resend")
	IssuedInvitation resend(@PathVariable UUID id) {
		return invitations.resend(id);
	}

	@PostMapping("/{id}/revoke")
	InvitationView revoke(@PathVariable UUID id, @RequestBody(required = false) OptionalReason request) {
		return invitations.revoke(id, request == null ? null : request.reason());
	}

	@GetMapping("/{id}/events")
	List<InvitationEventView> events(@PathVariable UUID id) {
		return invitations.historyOf(id);
	}

	record AcceptRequest(@NotBlank @Size(max = 200) String token) {
	}

	record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
	}

	record OptionalReason(@Size(max = 500) String reason) {
	}

}
