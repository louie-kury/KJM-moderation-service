package com.louiekury.moderation.report.adapter.out.mysql.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Objects;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Embeddable
public class SubmissionKeyId implements Serializable {
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "reporter_uuid", length = 36, nullable = false)
    private String reporterUuid;

    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "key_digest", length = 32, nullable = false)
    private byte[] keyDigest;

    protected SubmissionKeyId() {}

    public SubmissionKeyId(String reporterUuid, byte[] keyDigest) {
        this.reporterUuid = reporterUuid;
        this.keyDigest = keyDigest.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SubmissionKeyId that && Objects.equals(reporterUuid, that.reporterUuid)
            && Arrays.equals(keyDigest, that.keyDigest);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hashCode(reporterUuid) + Arrays.hashCode(keyDigest);
    }
}
