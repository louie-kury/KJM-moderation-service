package com.louiekury.moderation.report.adapter.out.http;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.louiekury.moderation.report.application.port.out.PostAuthorLookup;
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

@Component
public class BoardPostLookup implements PostAuthorLookup {

    private final RestClient board;

    public BoardPostLookup(@Value("${moderation.board.base-url}") URI baseUrl) {
        var httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var requests = new JdkClientHttpRequestFactory(httpClient);
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.board = RestClient.builder().baseUrl(baseUrl).requestFactory(requests).build();
    }

    @Override
    public Optional<UUID> findAuthor(UUID postId) {
        try {
            return board.get().uri("/api/posts/{postId}", postId).accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (status == 404) {
                        return Optional.empty();
                    }
                    if (status != 200) {
                        throw unavailable();
                    }
                    return Optional.of(readAuthor(response.bodyTo(BoardResponse.class), postId));
                });
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static UUID readAuthor(BoardResponse response, UUID postId) {
        if (response == null || response.data() == null
            || !postId.toString().equalsIgnoreCase(response.data().postUuid())
            || response.data().author() == null || response.data().author().memberUuid() == null) {
            throw unavailable();
        }
        String memberUuid = response.data().author().memberUuid();
        try {
            UUID author = UUID.fromString(memberUuid);
            if (!author.toString().equalsIgnoreCase(memberUuid)) {
                throw unavailable();
            }
            return author;
        } catch (IllegalArgumentException exception) {
            throw unavailable();
        }
    }

    private static IllegalStateException unavailable() {
        return new IllegalStateException("게시글 작성자를 확인할 수 없습니다.");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record BoardResponse(Post data) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Post(String postUuid, Author author) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Author(String memberUuid) {}
}
