package com.louiekury.moderation.report.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.louiekury.moderation.report.adapter.in.web.ReportController.ReportWrite;
import jakarta.validation.Validation;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReportWriteValidationTest {

    @Test
    @DisplayName("요청 VO는 필수 값 누락과 기존 contextPostId 입력을 검증한다")
    void validatesRequiredFieldsAndLegacyContext() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var body = new ReportWrite(null, null, null, null, "legacy", null);
            var properties = factory.getValidator().validate(body).stream()
                .map(violation -> violation.getPropertyPath().toString()).collect(Collectors.toSet());

            assertEquals(Set.of("targetType", "targetId", "content", "contextPostId"), properties);
        }
    }
}
