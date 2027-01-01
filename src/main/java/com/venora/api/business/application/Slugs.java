package com.venora.api.business.application;

import java.util.regex.Pattern;

import com.venora.api.shared.error.ApiException;

/** Booking page addresses: lowercase letters, digits and single hyphens. */
final class Slugs {

	private static final Pattern VALID = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");

	private Slugs() {
	}

	static String normalize(String raw) {
		String slug = raw == null ? "" : raw.strip().toLowerCase();
		if (slug.length() < 3 || slug.length() > 60 || !VALID.matcher(slug).matches()) {
			throw ApiException.invalidField("slug", "Use 3 to 60 lowercase letters, digits and hyphens.");
		}
		return slug;
	}

}
