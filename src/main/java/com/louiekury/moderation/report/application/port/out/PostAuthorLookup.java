package com.louiekury.moderation.report.application.port.out;

import java.util.Optional;
import java.util.UUID;

public interface PostAuthorLookup {
    Optional<UUID> findAuthor(UUID postId);
}
