package com.visitlog.api;

import org.springframework.context.annotation.Import;

@Import(MySqlContainerConfig.class)
class MySqlUploadListDiscardIT extends UploadListDiscardTest {
}
