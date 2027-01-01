package com.venora.api.config;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Browser tests start from an empty database: under the {@code e2e} profile only, drop every Venora schema before
 * migrating. Refuses any database whose name does not end in {@code -e2e}. Uses Flyway's own connection, because
 * the usual JDBC beans wait for migrations to finish.
 */
@Configuration(proxyBeanMethods = false)
@Profile("e2e")
class E2eDatabaseReset {

	@Bean
	FlywayMigrationStrategy resetThenMigrate() {
		return flyway -> {
			try (Connection connection = flyway.getConfiguration().getDataSource().getConnection();
					Statement statement = connection.createStatement()) {
				String database = connection.getCatalog();
				if (database == null || !database.endsWith("-e2e")) {
					throw new IllegalStateException("The e2e profile only resets a *-e2e database, not " + database);
				}
				List<String> schemas = new ArrayList<>();
				try (ResultSet rows = statement.executeQuery("""
						select nspname from pg_namespace
						where nspname not like 'pg\\_%' and nspname not in ('information_schema', 'public')
						""")) {
					while (rows.next()) {
						schemas.add(rows.getString(1));
					}
				}
				for (String schema : schemas) {
					statement.execute("drop schema \"" + schema.replace("\"", "\"\"") + "\" cascade");
				}
			}
			catch (SQLException ex) {
				throw new IllegalStateException("Could not reset the e2e database", ex);
			}
			flyway.migrate();
		};
	}

}
