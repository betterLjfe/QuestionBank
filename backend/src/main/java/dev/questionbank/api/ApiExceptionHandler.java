package dev.questionbank.api;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static dev.questionbank.support.Json.map;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiError.class)
    ResponseEntity<?> apiError(ApiError error) {
        return ResponseEntity.status(error.status).body(map("code", "REQUEST_FAILED", "message", error.getMessage(),
                "issues", List.of(), "correlationId", UUID.randomUUID().toString()));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<?> unexpected(Exception error) {
        String correlationId = UUID.randomUUID().toString();
        LOGGER.error("Unhandled API exception [{}]", correlationId, error);
        return ResponseEntity.internalServerError().body(map("code", "INTERNAL_ERROR", "message", "Lỗi máy chủ.",
                "issues", List.of(), "correlationId", correlationId));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<?> notFound(NoResourceFoundException error) {
        return ResponseEntity.status(404).body(map("code", "NOT_FOUND",
                "message", "Không tìm thấy đường dẫn API. Nếu vừa cập nhật ứng dụng, hãy khởi động lại backend.",
                "issues", List.of(), "correlationId", UUID.randomUUID().toString()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> malformed(HttpMessageNotReadableException error) {
        return ResponseEntity.badRequest().body(map("code", "MALFORMED_REQUEST", "message", "JSON không hợp lệ.",
                "issues", List.of(), "correlationId", UUID.randomUUID().toString()));
    }
}
