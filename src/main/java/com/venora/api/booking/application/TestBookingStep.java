package com.venora.api.booking.application;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.venora.api.platform.application.ActivityRecorder;
import com.venora.api.venue.application.SetupStep;

/** Setup requires a passed test booking before the owner can publish. */
@Component
class TestBookingStep implements SetupStep {

	private final ActivityRecorder activity;

	TestBookingStep(ActivityRecorder activity) {
		this.activity = activity;
	}

	@Override
	public String key() {
		return "testBooking";
	}

	@Override
	public String label() {
		return "Test a guest booking and a walk-in for the same hour";
	}

	@Override
	public boolean required() {
		return true;
	}

	@Override
	public boolean done(UUID businessId) {
		return activity.exists(businessId, TestBookingService.PASSED);
	}

}
