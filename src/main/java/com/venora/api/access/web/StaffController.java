package com.venora.api.access.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.access.application.InvitationService;
import com.venora.api.access.application.InvitationService.InvitationView;
import com.venora.api.access.application.InvitationService.IssuedInvitation;
import com.venora.api.access.application.MemberService;
import com.venora.api.access.application.MemberService.MemberView;
import com.venora.api.access.application.RoleService;
import com.venora.api.access.application.RoleService.RoleView;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Tag(name = "Staff and roles")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class StaffController {

	private final InvitationService invitations;

	private final MemberService members;

	private final RoleService roles;

	StaffController(InvitationService invitations, MemberService members, RoleService roles) {
		this.invitations = invitations;
		this.members = members;
		this.roles = roles;
	}

	/** Link for a manager or receptionist. Returned once; share it privately. */
	@PostMapping("/staff/invites")
	@ResponseStatus(HttpStatus.CREATED)
	IssuedInvitation invite(@PathVariable UUID businessId, @Valid @RequestBody StaffInviteRequest request) {
		return invitations.inviteStaff(businessId, request.inviteeName(), request.email(), request.roleId(),
				request.branchIds());
	}

	@GetMapping("/staff/invites")
	List<InvitationView> invites(@PathVariable UUID businessId) {
		return invitations.staffInvitations(businessId);
	}

	@GetMapping("/members")
	List<MemberView> members(@PathVariable UUID businessId) {
		return members.list(businessId);
	}

	@PatchMapping("/members/{memberId}")
	MemberView updateMember(@PathVariable UUID businessId, @PathVariable UUID memberId,
			@Valid @RequestBody MemberUpdateRequest request) {
		return members.update(businessId, memberId, request.roleId(), request.branchIds());
	}

	@PostMapping("/members/{memberId}/deactivate")
	MemberView deactivate(@PathVariable UUID businessId, @PathVariable UUID memberId,
			@Valid @RequestBody ReasonRequest request) {
		return members.deactivate(businessId, memberId, request.reason());
	}

	@GetMapping("/roles")
	List<RoleView> roles(@PathVariable UUID businessId) {
		return roles.list(businessId);
	}

	@PostMapping("/roles")
	@ResponseStatus(HttpStatus.CREATED)
	RoleView createRole(@PathVariable UUID businessId, @Valid @RequestBody RoleRequest request) {
		return roles.createCustom(businessId, request.name(), request.kind(), request.permissions());
	}

	@PutMapping("/roles/{roleId}")
	RoleView updateRole(@PathVariable UUID businessId, @PathVariable UUID roleId,
			@Valid @RequestBody RoleRequest request) {
		return roles.update(businessId, roleId, request.name(), request.permissions());
	}

	record StaffInviteRequest(@NotBlank @Size(max = 120) String inviteeName, @Email @Size(max = 254) String email,
			@NotNull UUID roleId, @NotEmpty List<UUID> branchIds) {
	}

	record MemberUpdateRequest(@NotNull UUID roleId, @NotEmpty List<UUID> branchIds) {
	}

	record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
	}

	record RoleRequest(@NotBlank @Size(max = 60) String name, String kind, @NotEmpty List<String> permissions) {
	}

}
