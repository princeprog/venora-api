package com.venora.api.business.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.venora.api.business.domain.DemoRequest;
import com.venora.api.business.domain.DemoRequestRepository;
import com.venora.api.shared.error.ApiException;
import com.venora.api.shared.security.CurrentUser;

/** Leads from the public demo form. Submitting one creates no business and no access. */
@Service
public class DemoRequestService {

	private final DemoRequestRepository requests;

	private final Clock clock;

	DemoRequestService(DemoRequestRepository requests, Clock clock) {
		this.requests = requests;
		this.clock = clock;
	}

	@Transactional
	public DemoRequestView submit(String venueName, String contactName, String email, String phone, String note) {
		return DemoRequestView.of(requests.save(new DemoRequest(venueName, contactName, email, phone, note)));
	}

	@Transactional(readOnly = true)
	public List<DemoRequestView> list(boolean includeClosed) {
		CurrentUser.requirePlatformAdmin();
		List<DemoRequest.Status> statuses = includeClosed ? List.of(DemoRequest.Status.values())
				: List.of(DemoRequest.Status.NEW, DemoRequest.Status.CONTACTED);
		return requests.findByStatusInOrderByCreatedAtDesc(statuses).stream().map(DemoRequestView::of).toList();
	}

	@Transactional
	public DemoRequestView markContacted(UUID id) {
		UUID adminId = CurrentUser.requirePlatformAdmin().userId();
		DemoRequest request = open(id);
		request.markContacted(adminId, Instant.now(clock));
		return DemoRequestView.of(request);
	}

	@Transactional
	public DemoRequestView decline(UUID id, String reason) {
		UUID adminId = CurrentUser.requirePlatformAdmin().userId();
		DemoRequest request = open(id);
		request.decline(reason, adminId, Instant.now(clock));
		return DemoRequestView.of(request);
	}

	private DemoRequest open(UUID id) {
		DemoRequest request = requests.findById(id).orElseThrow(() -> ApiException.notFound("Demo request"));
		if (!request.isOpen()) {
			throw ApiException.conflict("demo_request_closed", "This demo request was already converted or declined.");
		}
		return request;
	}

	public record DemoRequestView(UUID id, String venueName, String contactName, String email, String phone,
			String status, String note, UUID convertedBusinessId, String declineReason, Instant createdAt,
			Instant decidedAt) {

		static DemoRequestView of(DemoRequest r) {
			return new DemoRequestView(r.getId(), r.getVenueName(), r.getContactName(), r.getEmail(), r.getPhone(),
					r.getStatus().name().toLowerCase(), r.getNote(), r.getConvertedId(), r.getDeclineReason(),
					r.getCreatedAt(), r.getDecidedAt());
		}

	}

}
