package com.venora.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootTest
class DatabaseConnectionTests {

	@Autowired
	private JdbcClient jdbc;

	@Test
	void connectsToPostgres18() {
		int version = jdbc.sql("select current_setting('server_version_num')::int").query(Integer.class).single();

		assertThat(version / 10000).isEqualTo(18);
	}

	@Test
	void testsNeverUseTheDevelopmentDatabase() {
		String database = jdbc.sql("select current_database()").query(String.class).single();

		assertThat(database).endsWith("-test");
	}

}
