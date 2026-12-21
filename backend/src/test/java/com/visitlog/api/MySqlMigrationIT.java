package com.visitlog.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/** Runs every {@link MigrationTest} check (empty schema, V2 upgrade, constraints) against MySQL 8.4. */
@Import(MySqlContainerConfig.class)
class MySqlMigrationIT extends MigrationTest {

    @Test
    void runsOnMySql84() {
        // Guards against silently falling back to the H2 datasource of the "test" profile.
        assertThat(jdbc.sql("SELECT VERSION()").query(String.class).single()).startsWith("8.4.");
    }
}
