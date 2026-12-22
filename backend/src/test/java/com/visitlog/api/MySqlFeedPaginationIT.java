package com.visitlog.api;

import org.springframework.context.annotation.Import;

@Import(MySqlContainerConfig.class)
class MySqlFeedPaginationIT extends FeedPaginationTest {
}
