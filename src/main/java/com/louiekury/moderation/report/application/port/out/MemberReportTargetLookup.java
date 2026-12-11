package com.louiekury.moderation.report.application.port.out;

import java.util.UUID;

public interface MemberReportTargetLookup {
    enum MemberStatus {
        ACTIVE,
        WITHDRAWN,
        SUSPENDED,
        NOT_FOUND
    }

    /**
     * Returns the member profile state. An unavailable lookup must throw IllegalStateException.
     */
    MemberStatus findMember(UUID memberId);
}
