package com.louiekury.moderation.report.application.port.out;

import java.util.Optional;
import java.util.UUID;
import lombok.Getter;

public interface CommentReportTargetLookup {
    Optional<CommentTarget> findComment(UUID commentUuid);

    @Getter
    final class CommentTarget {
        private final UUID postUuid;
        private final UUID authorUuid;

        public CommentTarget(UUID postUuid, UUID authorUuid) {
            this.postUuid = postUuid;
            this.authorUuid = authorUuid;
        }
    }
}
