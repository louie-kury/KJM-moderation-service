package com.louiekury.moderation;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

public final class ModerationTestSchema {

    private ModerationTestSchema() {
    }

    public static void initialize(DataSource dataSource) throws SQLException {
        var schema = new EncodedResource(new ClassPathResource("db/moderation-test-schema.sql"), StandardCharsets.UTF_8);
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, schema);
        }
    }
}
