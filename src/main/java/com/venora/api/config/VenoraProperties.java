package com.venora.api.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Application settings under the {@code venora} prefix. */
@ConfigurationProperties("venora")
public record VenoraProperties(@DefaultValue Web web, @DefaultValue Session session, @DefaultValue Bootstrap bootstrap,
		@DefaultValue Links links, @DefaultValue Storage storage) {

	/** @param baseUrl origin of venora-web, used to build links shown to people */
	public record Web(@DefaultValue("http://localhost:3000") String baseUrl) {
	}

	public record Session(@DefaultValue("P7D") Duration ttl, @DefaultValue("PT12H") Duration idleTimeout,
			@DefaultValue("false") boolean cookieSecure, @DefaultValue("venora_session") String cookieName) {
	}

	/** Creates the first platform admin on startup when none exists and both values are set. */
	public record Bootstrap(String adminEmail, String adminPassword, @DefaultValue("Platform admin") String adminName) {
	}

	public record Links(@DefaultValue("PT24H") Duration invitationTtl, @DefaultValue("PT24H") Duration passwordResetTtl) {
	}

	public record Storage(@DefaultValue("./storage") String dir) {
	}

}
