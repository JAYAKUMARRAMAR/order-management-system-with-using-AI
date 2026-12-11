package com.jayakumar.ai_assistant_service.exception;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Map;
import java.util.TreeMap;

import com.jayakumar.ai_assistant_service.dto.AiTaskErrorResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.util.StringUtils;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<AiTaskErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException exception) {
        return error(
                HttpStatus.METHOD_NOT_ALLOWED,
                "METHOD_NOT_ALLOWED",
                "HTTP method is not supported for this endpoint",
                Map.of());
    }

    @ExceptionHandler(CustomerIdentityException.class)
    public ResponseEntity<AiTaskErrorResponse> handleInvalidCustomerIdentity(
            CustomerIdentityException exception) {
        return error(
                HttpStatus.UNAUTHORIZED,
                "INVALID_CUSTOMER_IDENTITY",
                "A valid authenticated customer identity is required",
                Map.of());
    }

    @ExceptionHandler(DocumentIngestionException.class)
    public ResponseEntity<AiTaskErrorResponse> handleInvalidDocument(
            DocumentIngestionException exception) {
        return error(
                HttpStatus.BAD_REQUEST,
                "INVALID_DOCUMENT",
                exception.getMessage(),
                Map.of());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<AiTaskErrorResponse> handleUploadTooLarge(
            MaxUploadSizeExceededException exception) {
        return error(
                HttpStatus.CONTENT_TOO_LARGE,
                "DOCUMENT_TOO_LARGE",
                "Document exceeds the 1 MiB size limit",
                Map.of());
    }

    @ExceptionHandler(QdrantClientException.class)
    public ResponseEntity<AiTaskErrorResponse> handleQdrantClientException(
            QdrantClientException exception) {
        return error(
                HttpStatus.BAD_GATEWAY,
                "VECTOR_STORE_ERROR",
                "The document vector store request failed",
                Map.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<AiTaskErrorResponse> handleMethodArgumentNotValid(
            MethodArgumentNotValidException exception) {
        Map<String, String> fieldErrors = new TreeMap<>();
        for (FieldError fieldError : exception.getBindingResult().getFieldErrors()) {
            addFieldError(fieldErrors, fieldError.getField(), fieldError.getDefaultMessage());
        }
        return error(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_FAILED",
                "Request validation failed",
                fieldErrors);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<AiTaskErrorResponse> handleHttpMessageNotReadable(
            HttpMessageNotReadableException exception) {
        return error(
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST_BODY",
                "Request body is missing or malformed",
                Map.of());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<AiTaskErrorResponse> handleConstraintViolation(
            ConstraintViolationException exception) {
        Map<String, String> fieldErrors = new TreeMap<>();
        for (ConstraintViolation<?> violation : exception.getConstraintViolations()) {
            addFieldError(
                    fieldErrors,
                    violation.getPropertyPath().toString(),
                    violation.getMessage());
        }
        return error(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_FAILED",
                "Request validation failed",
                fieldErrors);
    }

    @ExceptionHandler(OllamaClientException.class)
    public ResponseEntity<AiTaskErrorResponse> handleOllamaClientException(
            OllamaClientException exception) {
        if (hasCause(exception, HttpTimeoutException.class)
                || hasCause(exception, SocketTimeoutException.class)) {
            return error(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "AI_PROVIDER_TIMEOUT",
                    "The AI provider timed out",
                    Map.of());
        }
        if (hasCause(exception, ResourceAccessException.class)) {
            return error(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_PROVIDER_UNAVAILABLE",
                    "The AI provider is unavailable",
                    Map.of());
        }
        return error(
                HttpStatus.BAD_GATEWAY,
                "AI_PROVIDER_ERROR",
                "The AI provider request failed",
                Map.of());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<AiTaskErrorResponse> handleUnexpectedException(Exception exception) {
        LOGGER.error(
                "Unexpected exception handling AI task request: {}",
                exception.getClass().getName());
        return error(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "An unexpected error occurred",
                Map.of());
    }

    private static void addFieldError(
            Map<String, String> fieldErrors,
            String field,
            String message) {
        String safeMessage = StringUtils.hasText(message) ? message : "Invalid value";
        fieldErrors.merge(
                field,
                safeMessage,
                (existing, next) -> existing.equals(next) ? existing : existing + "; " + next);
    }

    private static boolean hasCause(
            Throwable exception,
            Class<? extends Throwable> causeType) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (causeType.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    private static ResponseEntity<AiTaskErrorResponse> error(
            HttpStatus status,
            String code,
            String message,
            Map<String, String> fieldErrors) {
        return ResponseEntity.status(status)
                .body(new AiTaskErrorResponse(code, message, fieldErrors));
    }
}
