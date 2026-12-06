package com.louiekury.moderation.report.adapter.out.mysql;

import com.louiekury.moderation.report.application.port.in.ReadPostReports.Entry;
import com.louiekury.moderation.report.application.port.in.ReadPostReports.Reason;
import com.louiekury.moderation.report.application.port.out.PostReportQuery;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPostReportQuery implements PostReportQuery {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcPostReportQuery(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Reason> activeReasons() {
        return jdbc.query("""
                SELECT code, name FROM report_reason
                WHERE target_type = 'POST' AND active = 1 ORDER BY id
                """, (rs, index) -> new Reason(rs.getString("code"), rs.getString("name")));
    }

    private String where(String status) {
        String owner = " WHERE r.reporter_uuid = :reporter AND r.target_type = 'POST'";
        return status == null ? owner : owner + " AND r.status = :status";
    }

    private MapSqlParameterSource filters(UUID reporter, String status) {
        return new MapSqlParameterSource("reporter", reporter.toString()).addValue("status", status);
    }

    @Override
    public long count(UUID reporter, String status) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM report r" + where(status), filters(reporter, status), Long.class);
    }

    @Override
    public List<Entry> history(UUID reporter, String status, long offset, int size) {
        String sql = """
                SELECT r.uuid, r.target_uuid, r.content, r.status, r.created_at, reason.code, reason.name
                FROM report r
                LEFT JOIN report_reason_pick pick ON pick.report_id = r.id
                LEFT JOIN report_reason reason ON reason.id = pick.report_reason_id
                """ + where(status) + " ORDER BY r.created_at DESC, r.uuid DESC LIMIT :size OFFSET :offset";
        var params = filters(reporter, status).addValue("offset", offset).addValue("size", size);
        return jdbc.query(sql, params, (rs, index) -> new Entry(
                rs.getString("uuid"), "POST", rs.getString("target_uuid"), false, null,
                rs.getString("code"), rs.getString("name"), rs.getString("content"), rs.getString("status"),
                rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)));
    }
}
