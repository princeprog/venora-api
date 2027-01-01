package com.venora.api.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import com.venora.api.identity.application.LoginThrottle;

import tools.jackson.databind.json.JsonMapper;

/**
 * Base for tests that run the whole application against venora-db-test. Each test starts from empty tables, with
 * the clock at 2027-03-01T00:00Z unless it sets another time.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({ TestClockConfig.class, Fixtures.class, RecordingCodeSender.class })
public abstract class IntegrationTest {

	@Autowired
	protected MockMvcTester mvc;

	@Autowired
	protected JsonMapper json;

	@Autowired
	protected JdbcClient jdbc;

	@Autowired
	protected MutableClock clock;

	@Autowired
	protected Fixtures fixtures;

	@Autowired
	private DatabaseCleaner cleaner;

	@Autowired
	private LoginThrottle throttle;

	@Autowired
	private com.venora.api.shared.ratelimit.RateLimiter rateLimiter;

	@Autowired
	protected RecordingCodeSender codes;

	protected TestApi api;

	@BeforeEach
	void resetState() {
		cleaner.clean();
		throttle.clear();
		rateLimiter.clear();
		codes.clear();
		clock.set(java.time.Instant.parse("2027-03-01T00:00:00Z"));
		api = new TestApi(mvc, json);
		fixtures.use(api);
	}

}
