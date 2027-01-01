package com.venora.api.customer.web;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.venora.api.customer.application.CustomerDirectory;
import com.venora.api.customer.application.CustomerDirectory.CustomerPage;
import com.venora.api.customer.application.CustomerDirectory.CustomerProfile;
import com.venora.api.customer.application.CustomerDirectory.CustomerUpdate;
import com.venora.api.customer.application.CustomerDirectory.NoteView;
import com.venora.api.customer.application.MembershipService;
import com.venora.api.customer.application.MembershipService.MembershipInput;
import com.venora.api.customer.application.MembershipService.MembershipView;
import com.venora.api.customer.application.VoucherService;
import com.venora.api.customer.application.VoucherService.VoucherChange;
import com.venora.api.customer.application.VoucherService.VoucherDetail;
import com.venora.api.customer.application.VoucherService.VoucherInput;
import com.venora.api.customer.application.VoucherService.VoucherView;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Guests of a business for staff with {@code customers.manage}: search, profile, corrections, notes and merging
 * duplicates. Memberships and vouchers are granted by owners and managers ({@code venue.manage}).
 */
@Tag(name = "Customers")
@RestController
@RequestMapping("/api/v1/businesses/{businessId}")
class CustomerController {

	private final CustomerDirectory directory;

	private final MembershipService memberships;

	private final VoucherService vouchers;

	CustomerController(CustomerDirectory directory, MembershipService memberships, VoucherService vouchers) {
		this.directory = directory;
		this.memberships = memberships;
		this.vouchers = vouchers;
	}

	@GetMapping("/customers")
	CustomerPage search(@PathVariable UUID businessId, @RequestParam(required = false) String q,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return directory.search(businessId, q, cursor, limit);
	}

	@GetMapping("/customers/{customerId}")
	CustomerProfile profile(@PathVariable UUID businessId, @PathVariable UUID customerId) {
		return directory.profile(businessId, customerId);
	}

	@PatchMapping("/customers/{customerId}")
	CustomerProfile update(@PathVariable UUID businessId, @PathVariable UUID customerId,
			@Valid @RequestBody CustomerRequest request) {
		return directory.update(businessId, customerId,
				new CustomerUpdate(request.name(), request.email(), request.phone(), request.reason()));
	}

	@PostMapping("/customers/{customerId}/notes")
	@ResponseStatus(HttpStatus.CREATED)
	NoteView addNote(@PathVariable UUID businessId, @PathVariable UUID customerId,
			@Valid @RequestBody NoteRequest request) {
		return directory.addNote(businessId, customerId, request.note());
	}

	/** Merges {@code duplicateId} into this guest. */
	@PostMapping("/customers/{customerId}/merge")
	CustomerProfile merge(@PathVariable UUID businessId, @PathVariable UUID customerId,
			@Valid @RequestBody MergeRequest request) {
		return directory.merge(businessId, customerId, request.duplicateId(), request.reason());
	}

	@PostMapping("/customers/{customerId}/memberships")
	@ResponseStatus(HttpStatus.CREATED)
	MembershipView addMembership(@PathVariable UUID businessId, @PathVariable UUID customerId,
			@Valid @RequestBody MembershipRequest request) {
		return memberships.create(businessId, customerId, new MembershipInput(request.name(), request.validFrom(),
				request.validTo(), request.discountBps()));
	}

	@GetMapping("/memberships")
	List<MembershipView> memberships(@PathVariable UUID businessId, @RequestParam(required = false) String state) {
		return memberships.list(businessId, state);
	}

	@PostMapping("/memberships/{membershipId}/cancel")
	MembershipView cancelMembership(@PathVariable UUID businessId, @PathVariable UUID membershipId,
			@Valid @RequestBody ReasonRequest request) {
		return memberships.cancel(businessId, membershipId, request.reason());
	}

	@GetMapping("/vouchers")
	List<VoucherView> vouchers(@PathVariable UUID businessId) {
		return vouchers.list(businessId);
	}

	@PostMapping("/vouchers")
	@ResponseStatus(HttpStatus.CREATED)
	VoucherView createVoucher(@PathVariable UUID businessId, @Valid @RequestBody VoucherRequest request) {
		return vouchers.create(businessId, new VoucherInput(request.code(), request.description(), request.kind(),
				request.value(), request.startsAt(), request.endsAt(), request.maxUses(), request.perGuest()));
	}

	@GetMapping("/vouchers/{voucherId}")
	VoucherDetail voucher(@PathVariable UUID businessId, @PathVariable UUID voucherId) {
		return vouchers.get(businessId, voucherId);
	}

	@PatchMapping("/vouchers/{voucherId}")
	VoucherView updateVoucher(@PathVariable UUID businessId, @PathVariable UUID voucherId,
			@Valid @RequestBody VoucherChangeRequest request) {
		return vouchers.update(businessId, voucherId, new VoucherChange(request.description(), request.endsAt(),
				request.maxUses(), request.perGuest(), request.active()));
	}

	/** {@code reason} is recorded in the activity history. */
	record CustomerRequest(@Size(max = 120) String name, @Size(max = 254) String email, @Size(max = 40) String phone,
			@Size(max = 500) String reason) {
	}

	record NoteRequest(@NotBlank @Size(max = 2000) String note) {
	}

	record MergeRequest(@NotNull UUID duplicateId, @NotBlank @Size(max = 500) String reason) {
	}

	/** {@code validTo} is the last day included; empty means no end. {@code discountBps}: 100 = 1%. */
	record MembershipRequest(@Size(max = 80) String name, LocalDate validFrom, LocalDate validTo,
			Integer discountBps) {
	}

	record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
	}

	/** {@code value}: basis points for percent, centavos for amount. */
	record VoucherRequest(@Size(max = 32) String code, @Size(max = 200) String description, String kind, Long value,
			Instant startsAt, Instant endsAt, Integer maxUses, Integer perGuest) {
	}

	record VoucherChangeRequest(@Size(max = 200) String description, Instant endsAt, Integer maxUses,
			Integer perGuest, Boolean active) {
	}

}
