package com.venora.api.booking.application;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.venora.api.booking.application.ReservationBalances.Balance;
import com.venora.api.booking.domain.Reservation;
import com.venora.api.booking.domain.WaitlistEntry;
import com.venora.api.business.application.BranchService;
import com.venora.api.business.application.BranchService.BranchView;
import com.venora.api.business.application.BusinessService;
import com.venora.api.customer.application.CustomerService;
import com.venora.api.customer.application.CustomerService.CustomerView;
import com.venora.api.platform.application.Outbox;
import com.venora.api.venue.application.SpaceService;

/**
 * Writes booking events to the outbox with what messages and the live calendar need. Guest contacts stay inside
 * Venora's own tables; public responses never include them.
 */
@Component
class BookingNotices {

	private final Outbox outbox;

	private final BookingViews views;

	private final CustomerService customers;

	private final SpaceService spaces;

	private final BranchService branches;

	private final BusinessService businesses;

	BookingNotices(Outbox outbox, BookingViews views, CustomerService customers, SpaceService spaces,
			BranchService branches, BusinessService businesses) {
		this.outbox = outbox;
		this.views = views;
		this.customers = customers;
		this.spaces = spaces;
		this.branches = branches;
		this.businesses = businesses;
	}

	void announce(Reservation r, String topic, Map<String, Object> extra) {
		BranchView branch = branches.get(r.getBusinessId(), r.getBranchId());
		CustomerView customer = customers.get(r.getBusinessId(), r.getCustomerId());
		Balance balance = views.balance(r);
		Map<String, Object> p = new LinkedHashMap<>();
		p.put("reservationId", r.getId().toString());
		p.put("branchId", r.getBranchId().toString());
		p.put("spaceId", r.getSpaceId().toString());
		p.put("reference", r.getReference());
		p.put("state", r.getState().value());
		p.put("businessName", businesses.get(r.getBusinessId()).name());
		p.put("branchName", branch.name());
		p.put("branchAddress", branch.address());
		p.put("spaceName", spaces.find(r.getSpaceId()).name());
		p.put("timeZone", branch.timeZone());
		p.put("startsAt", r.getStartsAt().toString());
		p.put("endsAt", r.getEndsAt().toString());
		p.put("total", r.getTotal());
		p.put("deposit", r.getDeposit());
		p.put("paid", balance.paid());
		p.put("balance", balance.balance());
		p.put("holdUntil", r.getHoldUntil() == null ? null : r.getHoldUntil().toString());
		p.put("customerName", customer.name());
		p.put("email", customer.email());
		p.put("phone", customer.phone());
		p.putAll(extra);
		outbox.add(r.getBusinessId(), topic, p);
	}

	/** Waiting-list events: the guest's messages and the live calendar. */
	void announce(WaitlistEntry e, String topic, Map<String, Object> extra) {
		BranchView branch = branches.get(e.getBusinessId(), e.getBranchId());
		CustomerView customer = customers.get(e.getBusinessId(), e.getCustomerId());
		Map<String, Object> p = new LinkedHashMap<>();
		p.put("entryId", e.getId().toString());
		p.put("branchId", e.getBranchId().toString());
		p.put("spaceId", e.getSpaceId().toString());
		p.put("state", e.getState().value());
		p.put("businessName", businesses.get(e.getBusinessId()).name());
		p.put("branchName", branch.name());
		p.put("branchAddress", branch.address());
		p.put("spaceName", spaces.find(e.getSpaceId()).name());
		p.put("timeZone", branch.timeZone());
		p.put("startsAt", e.getStartsAt().toString());
		p.put("endsAt", e.getEndsAt().toString());
		p.put("customerName", customer.name());
		p.put("email", customer.email());
		p.put("phone", customer.phone());
		p.putAll(extra);
		outbox.add(e.getBusinessId(), topic, p);
	}

}
