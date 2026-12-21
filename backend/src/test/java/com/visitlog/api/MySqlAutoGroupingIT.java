package com.visitlog.api;

import org.springframework.context.annotation.Import;

/** Runs every {@link AutoGroupingTest} check against MySQL 8.4: DATETIME, DECIMAL and BOOLEAN round trips. */
@Import(MySqlContainerConfig.class)
class MySqlAutoGroupingIT extends AutoGroupingTest {
}
