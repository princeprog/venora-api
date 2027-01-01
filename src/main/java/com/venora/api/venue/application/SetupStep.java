package com.venora.api.venue.application;

import java.util.UUID;

/**
 * A setup checklist item owned by another module, such as the test booking. Required steps must be done before the
 * owner can publish the booking page.
 */
public interface SetupStep {

	String key();

	String label();

	boolean required();

	boolean done(UUID businessId);

}
