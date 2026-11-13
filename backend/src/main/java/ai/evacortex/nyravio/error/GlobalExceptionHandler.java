/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.error;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final byte[] spaIndexHtml;

    public GlobalExceptionHandler(
            @Value("${nyravio.spa.enabled:false}") boolean spaEnabled,
            @Value("${nyravio.spa.frontend-dir:/app/frontend/static}") String spaFrontendDir) {
        byte[] html = null;
        if (spaEnabled) {
            Path indexPath = Path.of(spaFrontendDir, "index.html");
            try {
                html = Files.readAllBytes(indexPath);
                log.info("SPA fallback loaded ({} bytes) from {}", html.length, indexPath);
            } catch (IOException e) {
                log.warn("SPA enabled but index.html not readable at {}", indexPath);
            }
        }
        this.spaIndexHtml = html;
    }

    private static final String AUTH_FAILED = "Authentication failed";
    private static final String ACCESS_DENIED = "You do not have permission to access this resource";
    private static final String INTERNAL_ERROR = "An unexpected error occurred";
    private static final String REDACTED = "***";

    private static final Set<String> SENSITIVE_FIELDS = Set.of(
            "password", "secret", "token", "credential", "apikey",
            "api_key", "apiKey", "accessToken", "refreshToken");

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex,
                                                          HttpServletRequest request) {
        List<ErrorResponse.FieldError> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new ErrorResponse.FieldError(
                        fe.getField(), redactIfSensitive(fe.getField(), fe.getRejectedValue()),
                        fe.getDefaultMessage()))
                .toList();
        return respond(HttpStatus.BAD_REQUEST, "Validation failed", request, fieldErrors, null);
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ErrorResponse> handleBind(BindException ex, HttpServletRequest request) {
        List<ErrorResponse.FieldError> fieldErrors = ex.getFieldErrors().stream()
                .map(fe -> new ErrorResponse.FieldError(
                        fe.getField(), redactIfSensitive(fe.getField(), fe.getRejectedValue()),
                        fe.getDefaultMessage()))
                .toList();
        return respond(HttpStatus.BAD_REQUEST, "Validation failed", request, fieldErrors, null);
    }

    @ExceptionHandler(RateLimitException.class)
    public ResponseEntity<ErrorResponse> handleRateLimit(RateLimitException ex,
                                                         HttpServletRequest request) {
        return respond(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), request, null, ex.retryAfterSeconds());
    }

    @ExceptionHandler(NyravioException.class)
    public ResponseEntity<ErrorResponse> handleNyravio(NyravioException ex,
                                                       HttpServletRequest request) {
        return respond(ex.httpStatus(), ex.getMessage(), request, null, null);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthentication(AuthenticationException ex,
                                                              HttpServletRequest request) {
        return respond(HttpStatus.UNAUTHORIZED, AUTH_FAILED, request, null, null);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex,
                                                            HttpServletRequest request) {
        return respond(HttpStatus.FORBIDDEN, ACCESS_DENIED, request, null, null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<?> handleNotFound(NoResourceFoundException ex,
                                            HttpServletRequest request) {
        if (spaIndexHtml != null && isSpaRoute(request)) {
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_HTML)
                    .body(spaIndexHtml);
        }
        return respond(HttpStatus.NOT_FOUND, "Resource not found", request, null, null);
    }

    private static boolean isSpaRoute(HttpServletRequest request) {
        if (!"GET".equals(request.getMethod())) {
            return false;
        }
        String uri = request.getRequestURI();
        if (uri.startsWith("/api/") || uri.startsWith("/health/") || uri.startsWith("/actuator/")) {
            return false;
        }
        String lastSegment = uri.substring(uri.lastIndexOf('/') + 1);
        return !lastSegment.contains(".");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex,
                                                                HttpServletRequest request) {
        return respond(HttpStatus.METHOD_NOT_ALLOWED, "Request method not allowed", request, null, null);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex,
                                                                     HttpServletRequest request) {
        return respond(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Media type not supported", request, null, null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> handleMissingParam(MissingServletRequestParameterException ex,
                                                            HttpServletRequest request) {
        return respond(HttpStatus.BAD_REQUEST, ex.getMessage(), request, null, null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                            HttpServletRequest request) {
        String message = "Invalid value for parameter: " + ex.getName();
        return respond(HttpStatus.BAD_REQUEST, message, request, null, null);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(MaxUploadSizeExceededException ex,
                                                              HttpServletRequest request) {
        return respond(HttpStatus.CONTENT_TOO_LARGE, "File size exceeds the maximum allowed limit",
                request, null, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException ex,
                                                            HttpServletRequest request) {
        log.warn("Malformed request body [correlationId={}]: {}",
                request.getAttribute(CorrelationFilter.ATTRIBUTE), ex.getMessage());
        return respond(HttpStatus.BAD_REQUEST, "Malformed request body", request, null, null);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex,
                                                                HttpServletRequest request) {
        return respond(HttpStatus.BAD_REQUEST, "Invalid request", request, null, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex,
                                                          HttpServletRequest request) {
        log.error("Unhandled exception [correlationId={}]",
                request.getAttribute(CorrelationFilter.ATTRIBUTE), ex);
        return respond(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR, request, null, null);
    }

    private ResponseEntity<ErrorResponse> respond(HttpStatus status, String message,
                                                   HttpServletRequest request,
                                                   List<ErrorResponse.FieldError> fieldErrors,
                                                   Long retryAfter) {
        String correlationId = (String) request.getAttribute(CorrelationFilter.ATTRIBUTE);
        ErrorResponse body = new ErrorResponse(
                Instant.now(),
                status.value(),
                status.getReasonPhrase(),
                message,
                request.getRequestURI(),
                correlationId,
                fieldErrors,
                retryAfter);
        return ResponseEntity.status(status).body(body);
    }

    private static Object redactIfSensitive(String fieldName, Object value) {
        if (value == null) {
            return null;
        }
        String lower = fieldName.toLowerCase(java.util.Locale.ROOT);
        for (String sensitive : SENSITIVE_FIELDS) {
            if (lower.contains(sensitive.toLowerCase(java.util.Locale.ROOT))) {
                return REDACTED;
            }
        }
        return value;
    }
}
