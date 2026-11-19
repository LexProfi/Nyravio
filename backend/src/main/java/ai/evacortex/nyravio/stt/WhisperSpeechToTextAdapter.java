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
package ai.evacortex.nyravio.stt;

import ai.evacortex.nyravio.net.BoundedBodyHandler;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ProviderConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class WhisperSpeechToTextAdapter implements SpeechToTextProviderAdapter {

    private static final Logger log =
            LoggerFactory.getLogger(WhisperSpeechToTextAdapter.class);

    private static final String PROVIDER_NAME = "openai";
    private static final String TRANSCRIPTIONS_PATH =
            "/v1/audio/transcriptions";
    private static final Duration DEFAULT_CONNECT_TIMEOUT =
            Duration.ofSeconds(5);
    private static final Pattern LANGUAGE_PATTERN =
            Pattern.compile("^[a-zA-Z]{2,3}$");
    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "audio/webm", "audio/mp3", "audio/mpeg", "audio/wav",
            "audio/x-wav", "audio/mp4", "audio/m4a", "audio/ogg",
            "audio/x-m4a", "video/webm", "audio/mpga", "audio/flac",
            "audio/x-flac");

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final OutboundEndpointValidator endpointValidator;

    @Autowired
    public WhisperSpeechToTextAdapter(ObjectMapper objectMapper,
                                       OutboundEndpointValidator endpointValidator) {
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    WhisperSpeechToTextAdapter(ObjectMapper objectMapper,
                                HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.endpointValidator = null;
        this.httpClient = httpClient;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    @Override
    public boolean supports(String modelId) {
        if (modelId == null) return false;
        return modelId.startsWith("whisper")
                || modelId.startsWith("gpt-4o-transcribe")
                || modelId.startsWith("gpt-4o-mini-transcribe")
                || modelId.equals("gpt-transcribe");
    }

    @Override
    public SpeechToTextResult transcribe(SpeechToTextRequest request,
                                          SpeechToTextConfig config) {
        String boundary = "----NyravioSTT" + UUID.randomUUID()
                .toString().replace("-", "");
        String model = config.whisperModel();
        String language = sanitizeLanguage(request.languageHint());

        byte[] multipartBody = buildMultipartBody(
                boundary, request.audioData(), request.filename(),
                request.mimeType(), model, language);

        String endpoint = resolveEndpoint(request.connection(), config);

        Duration readTimeout = Duration.ofSeconds(config.callTimeoutSeconds());

        HttpRequest.Builder httpBuilder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .header("Content-Type",
                        "multipart/form-data; boundary=" + boundary)
                .timeout(readTimeout)
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody));

        applyAuth(httpBuilder, request.connection());
        applyCustomHeaders(httpBuilder, request.connection());

        try {
            HttpResponse<String> response = httpClient.send(
                    httpBuilder.build(),
                    BoundedBodyHandler.ofString(2_097_152));

            int status = response.statusCode();
            if (status == 429) {
                throw new SpeechToTextException(
                        SpeechToTextException.ErrorCode.PROVIDER_RATE_LIMITED,
                        "Transcription provider rate limit exceeded");
            }
            if (status == 413) {
                throw new SpeechToTextException(
                        SpeechToTextException.ErrorCode.AUDIO_TOO_LARGE,
                        "Audio file exceeds provider size limit");
            }
            if (status >= 400) {
                log.warn("Whisper API returned HTTP {}: {}",
                        status, extractErrorMessage(response.body()));
                throw new SpeechToTextException(
                        SpeechToTextException.ErrorCode.TRANSCRIPTION_FAILED,
                        "Transcription failed (provider returned HTTP "
                                + status + ")");
            }

            return parseResponse(response.body());
        } catch (SpeechToTextException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.TRANSCRIPTION_FAILED,
                    "Transcription request interrupted", e);
        } catch (Exception e) {
            log.warn("Failed to call Whisper API: {}", e.getMessage());
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Failed to communicate with transcription provider", e);
        }
    }

    private SpeechToTextResult parseResponse(String responseBody) {
        JsonNode root = objectMapper.readTree(responseBody);

        String text = "";
        JsonNode textNode = root.get("text");
        if (textNode != null && textNode.isString()) {
            text = textNode.asString();
        }

        String detectedLanguage = null;
        JsonNode langNode = root.get("language");
        if (langNode != null && langNode.isString()) {
            detectedLanguage = langNode.asString();
        }

        Long durationMs = null;
        JsonNode durationNode = root.get("duration");
        if (durationNode != null && durationNode.isNumber()) {
            durationMs = Math.round(durationNode.doubleValue() * 1000);
        }

        return new SpeechToTextResult(text, detectedLanguage, durationMs);
    }

    private String extractErrorMessage(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode errorNode = root.get("error");
            if (errorNode != null) {
                JsonNode msgNode = errorNode.get("message");
                if (msgNode != null && msgNode.isString()) {
                    return msgNode.asString();
                }
            }
        } catch (Exception ignored) {
            // fall through
        }
        if (body != null && body.length() > 200) {
            return body.substring(0, 200) + "...";
        }
        return body != null ? body : "";
    }

    private static byte[] buildMultipartBody(
            String boundary, byte[] audioData, String filename,
            String mimeType, String model, String language) {

        String crlf = "\r\n";
        StringBuilder textParts = new StringBuilder();

        // model field
        textParts.append("--").append(boundary).append(crlf);
        textParts.append("Content-Disposition: form-data; name=\"model\"")
                .append(crlf).append(crlf);
        textParts.append(model).append(crlf);

        // response_format field
        textParts.append("--").append(boundary).append(crlf);
        textParts.append(
                "Content-Disposition: form-data; name=\"response_format\"")
                .append(crlf).append(crlf);
        textParts.append("verbose_json").append(crlf);

        // language field (optional)
        if (language != null && !language.isBlank()
                && !"auto".equals(language)) {
            textParts.append("--").append(boundary).append(crlf);
            textParts.append(
                    "Content-Disposition: form-data; name=\"language\"")
                    .append(crlf).append(crlf);
            textParts.append(language).append(crlf);
        }

        // file field header — sanitize to prevent header injection
        String safeFilename = sanitizeFilename(filename);
        String safeMime = sanitizeMimeType(mimeType);
        textParts.append("--").append(boundary).append(crlf);
        textParts.append("Content-Disposition: form-data; name=\"file\"; ")
                .append("filename=\"").append(safeFilename).append("\"")
                .append(crlf);
        textParts.append("Content-Type: ").append(safeMime)
                .append(crlf).append(crlf);

        byte[] header = textParts.toString().getBytes(StandardCharsets.UTF_8);
        byte[] footer = (crlf + "--" + boundary + "--" + crlf)
                .getBytes(StandardCharsets.UTF_8);

        byte[] result = new byte[header.length + audioData.length
                + footer.length];
        System.arraycopy(header, 0, result, 0, header.length);
        System.arraycopy(audioData, 0, result, header.length,
                audioData.length);
        System.arraycopy(footer, 0, result,
                header.length + audioData.length, footer.length);
        return result;
    }

    private String resolveEndpoint(ProviderConnection connection,
                                    SpeechToTextConfig config) {
        String endpoint;
        if (config.whisperEndpoint() != null
                && !config.whisperEndpoint().isBlank()) {
            String custom = config.whisperEndpoint().strip();
            if (custom.endsWith("/")) {
                custom = custom.substring(0, custom.length() - 1);
            }
            endpoint = custom.endsWith(TRANSCRIPTIONS_PATH)
                    ? custom
                    : custom + TRANSCRIPTIONS_PATH;
        } else {
            String baseUrl = connection.baseUrl();
            if (baseUrl == null || baseUrl.isBlank()) {
                baseUrl = "https://api.openai.com";
            }
            if (baseUrl.endsWith("/")) {
                baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
            }
            endpoint = baseUrl + TRANSCRIPTIONS_PATH;
        }
        validateEndpointUrl(endpoint);
        return endpoint;
    }

    private void validateEndpointUrl(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme();
        if (scheme == null
                || (!"http".equals(scheme) && !"https".equals(scheme))) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Invalid transcription endpoint URL scheme");
        }
        // Admin-configured STT endpoints may be local (self-hosted Whisper),
        // so allow private networks.
        if (endpointValidator != null) {
            endpointValidator.validate(url, true);
        }
    }

    private static String sanitizeFilename(String name) {
        if (name == null || name.isBlank()) {
            return "audio.webm";
        }
        return name.replaceAll("[\"\\r\\n/\\\\]", "_");
    }

    private static String sanitizeMimeType(String mimeType) {
        if (mimeType != null && ALLOWED_MIME_TYPES.contains(
                mimeType.toLowerCase(Locale.ROOT))) {
            return mimeType;
        }
        return "audio/webm";
    }

    private static String sanitizeLanguage(String language) {
        if (language == null || language.isBlank()
                || "auto".equals(language)) {
            return null;
        }
        if (!LANGUAGE_PATTERN.matcher(language).matches()) {
            log.warn("Invalid language hint rejected: {}", language);
            return null;
        }
        return language;
    }

    private static void applyCustomHeaders(HttpRequest.Builder builder,
                                            ProviderConnection connection) {
        Map<String, String> customHeaders = connection.customHeaders();
        if (customHeaders == null) return;
        customHeaders.forEach((name, value) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if ("authorization".equals(lower)
                    || "content-type".equals(lower)) {
                return;
            }
            builder.header(name, value);
        });
    }

    private static void applyAuth(HttpRequest.Builder builder,
                                   ProviderConnection connection) {
        String credential = connection.credential();
        AuthStrategy strategy = connection.authStrategy();
        if (strategy == null) {
            strategy = AuthStrategy.BEARER_TOKEN;
        }

        if ((credential == null || credential.isBlank())
                && strategy != AuthStrategy.NONE) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Provider connection has no credential configured");
        }

        if (credential == null || credential.isBlank()) {
            return;
        }

        switch (strategy) {
            case BEARER_TOKEN, CLOUD_KEY_VERSIONED ->
                    builder.header("Authorization", "Bearer " + credential);
            case CUSTOM_HEADER ->
                    builder.header("X-Api-Key", credential);
            case MCP_OAUTH -> throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "MCP OAuth is not valid for speech-to-text providers");
            case NONE -> { }
        }
    }
}
