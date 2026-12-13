package com.louiekury.moderation.report.adapter.out.http;

import com.louiekury.moderation.report.application.port.out.CommentReportTargetLookup;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

@Component
public class CommentReportTargetAdapter implements CommentReportTargetLookup {
    private final RestClient commentClient;

    public CommentReportTargetAdapter(@Value("${moderation.comment.base-url}") URI baseUrl) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(httpClient);
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.commentClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
    }

    @Override
    public Optional<CommentTarget> findComment(UUID commentUuid) {
        try {
            return commentClient.get().uri("/api/comments/{commentUuid}", commentUuid)
                .accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 404) {
                        return Optional.empty();
                    }
                    if (status != 200) {
                        throw unavailable();
                    }
                    return readTarget(response.bodyTo(JsonNode.class), commentUuid);
                });
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static Optional<CommentTarget> readTarget(JsonNode response, UUID commentUuid) {
        if (response == null) {
            throw unavailable();
        }
        JsonNode data = response.path("data");
        JsonNode deleted = data.path("deleted");
        if (!commentUuid.equals(readUuid(data.path("commentUuid"))) || !deleted.isBoolean()) {
            throw unavailable();
        }
        if (deleted.asBoolean()) {
            return Optional.empty();
        }
        JsonNode parent = data.path("parentCommentUuid");
        if (!parent.isNull() && !parent.isMissingNode()) {
            readUuid(parent);
        }
        return Optional.of(new CommentTarget(readUuid(data.path("postUuid")), readUuid(data.path("authorUuid"))));
    }

    private static UUID readUuid(JsonNode node) {
        if (!node.isString()) {
            throw unavailable();
        }
        String value = node.asString();
        try {
            UUID uuid = UUID.fromString(value);
            if (uuid.toString().equalsIgnoreCase(value)) {
                return uuid;
            }
        } catch (IllegalArgumentException invalidUuid) {
            throw unavailable();
        }
        throw unavailable();
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("댓글을 확인할 수 없습니다.");
    }
}
