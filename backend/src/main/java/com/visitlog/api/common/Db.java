package com.visitlog.api.common;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/** Small JDBC helpers shared by MySQL and the H2 (MODE=MySQL) test database. */
public final class Db {

    private Db() {
    }

    /** Executes an INSERT and returns the generated BIGINT id. */
    public static long insert(JdbcClient.StatementSpec statement) {
        KeyHolder keys = new GeneratedKeyHolder();
        statement.update(keys);
        List<Map<String, Object>> rows = keys.getKeyList();
        if (rows.size() == 1) {
            Map<String, Object> row = rows.get(0);
            if (row.size() == 1) {
                return ((Number) row.values().iterator().next()).longValue();
            }
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                String name = entry.getKey();
                if ("id".equalsIgnoreCase(name) || "GENERATED_KEY".equalsIgnoreCase(name)) {
                    return ((Number) entry.getValue()).longValue();
                }
            }
        }
        throw new IllegalStateException("Generated key was not returned");
    }
}
