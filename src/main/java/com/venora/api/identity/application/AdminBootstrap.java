package com.venora.api.identity.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.venora.api.config.VenoraProperties;

/** Creates the first platform admin from VENORA_ADMIN_EMAIL and VENORA_ADMIN_PASSWORD when none exists. */
@Component
class AdminBootstrap implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

	private final AccountService accounts;

	private final VenoraProperties.Bootstrap settings;

	AdminBootstrap(AccountService accounts, VenoraProperties properties) {
		this.accounts = accounts;
		this.settings = properties.bootstrap();
	}

	@Override
	public void run(ApplicationArguments args) {
		if (settings == null || isBlank(settings.adminEmail()) || isBlank(settings.adminPassword())) {
			return;
		}
		accounts.createPlatformAdminIfNone(settings.adminEmail(), settings.adminName(), settings.adminPassword())
			.ifPresent(admin -> log.info("Created the first platform admin account for {}", admin.email()));
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}

}
