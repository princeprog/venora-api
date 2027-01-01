package com.venora.api.support;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Empties every Venora table except the seeded reference data. TRUNCATE skips the append-only row triggers. */
@Component
public class DatabaseCleaner {

	private static final List<String> KEEP = List.of("billing.subscription_plans", "billing.plan_features",
			"access.permissions");

	private final JdbcClient jdbc;

	private String statement;

	DatabaseCleaner(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public void clean() {
		if (statement == null) {
			List<String> tables = jdbc.sql("""
					select schemaname || '.' || tablename from pg_tables
					where schemaname not in ('pg_catalog', 'information_schema', 'flyway', 'public')
					""").query(String.class).list().stream().filter(t -> !KEEP.contains(t)).toList();
			statement = tables.isEmpty() ? "" : "truncate " + String.join(", ", tables) + " cascade";
		}
		if (!statement.isEmpty()) {
			jdbc.sql(statement).update();
		}
	}

}
