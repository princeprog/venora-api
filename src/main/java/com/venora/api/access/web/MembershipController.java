package com.venora.api.access.web;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.access.application.MemberService;
import com.venora.api.access.application.MemberService.MembershipView;

import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Account")
@RestController
class MembershipController {

	private final MemberService members;

	MembershipController(MemberService members) {
		this.members = members;
	}

	/** Businesses the signed-in person can open, with their role and branches in each. */
	@GetMapping("/api/v1/me/memberships")
	List<MembershipView> memberships() {
		return members.mine();
	}

}
