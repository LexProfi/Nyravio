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

import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import ai.evacortex.nyravio.llm.AuthStrategy;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.llm.ProviderType;
import java.net.URI;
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
            Pattern.compile("^[a-zA-Z]{2}$");
    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "audio/webm", "audio/mp3", "audio/mpeg", "audio/wav",
            "audio/x-wav", "audio/mp4", "audio/m4a", "audio/ogg",
            "audio/x-m4a", "video/webm", "audio/mpga", "audio/flac",
            "audio/x-flac");

    private final ObjectMapper objectMapper;
    private final SsrfSafeTransport transport;
    private final OutboundEndpointValidator endpointValidator;

    @Autowired
    public WhisperSpeechToTextAdapter(ObjectMapper objectMapper,
                                       OutboundEndpointValidator endpointValidator,
                                       SsrfSafeTransport transport) {
        this.objectMapper = objectMapper;
        this.endpointValidator = endpointValidator;
        this.transport = transport;
    }

    WhisperSpeechToTextAdapter(ObjectMapper objectMapper,
                                SsrfSafeTransport transport) {
        this.objectMapper = objectMapper;
        this.endpointValidator = null;
        this.transport = transport;
    }

    @Override
    public String providerName() {
        return PROVIDER_NAME;
    }

    private static final Set<String> OPENAI_MODELS = Set.of("whisper-1", "gpt-transcribe",
            "gpt-4o-transcribe", "gpt-4o-mini-transcribe", "gpt-4o-mini-transcribe-2025-12-15",
            "gpt-4o-transcribe-diarize");

    @Override
    public boolean supports(String modelId, String endpoint) {
        if (modelId == null || !modelId.matches("[a-zA-Z0-9._/-]{1,128}") || endpoint == null) return false;
        try {
            URI url = URI.create(endpoint);
            if (url.getHost() == null || url.getRawQuery() != null || url.getRawUserInfo() != null
                    || url.getRawFragment() != null || !Set.of("http", "https").contains(url.getScheme())) return false;
            if (url.getHost().equalsIgnoreCase("api.openai.com")) {
                return "https".equals(url.getScheme()) && OPENAI_MODELS.contains(modelId);
            }
            // Compatible servers can expose their own model identifiers.
            return !modelId.startsWith("gpt-") || OPENAI_MODELS.contains(modelId);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    @Override
    public SpeechToTextResult transcribe(SpeechToTextRequest request,
                                          SpeechToTextConfig config) {
        boolean allowPrivate =
                request.connection().providerType() == ProviderType.LOCAL;
        String boundary = "----NyravioSTT" + UUID.randomUUID()
                .toString().replace("-", "");
        String model = config.whisperModel();
        String language = sanitizeLanguage(request.languageHint());

        if (model == null || !model.matches("[a-zA-Z0-9._/-]{1,128}")) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Invalid transcription model");
        }

        String endpoint = resolveEndpoint(request.connection(), config,
                allowPrivate);

        if (!supports(model, endpoint)) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Check the transcription model and address");
        }
        if ("api.openai.com".equalsIgnoreCase(URI.create(endpoint).getHost())
                && request.audioData().length > 25_000_000) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.AUDIO_TOO_LARGE,
                    "Audio exceeds the 25 MB transcription limit");
        }
        byte[] multipartBody = buildMultipartBody(boundary, request.audioData(), request.filename(),
                request.mimeType(), model, language);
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
            HttpResponse<String> response = transport.sendBounded(
                    httpBuilder.build(), readTimeout, 2_097_152, allowPrivate);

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
            if (status < 200 || status >= 300) {
                log.warn("Transcription provider returned HTTP {}", status);
                throw new SpeechToTextException(
                        SpeechToTextException.ErrorCode.TRANSCRIPTION_FAILED,
                        "Transcription failed (provider returned HTTP "
                                + status + ")");
            }

            return parseResponse(response.body());
        } catch (SpeechToTextException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Transcription transport failure: {}", e.getClass().getSimpleName());
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Failed to communicate with transcription provider", e);
        }
    }

    private SpeechToTextResult parseResponse(String responseBody) {
        JsonNode root = objectMapper.readTree(responseBody);

        JsonNode textNode = root == null ? null : root.get("text");
        if (textNode == null || !textNode.isString()) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.TRANSCRIPTION_FAILED,
                    "Invalid transcription response");
        }
        String text = textNode.asString();

        String detectedLanguage = null;
        JsonNode langNode = root.get("language");
        JsonNode languages = root.get("languages");
        if (languages != null && languages.isArray() && !languages.isEmpty()) {
            // The public field describes a single language. Do not guess for mixed speech.
            JsonNode code = languages.size() == 1 ? languages.get(0).get("code") : null;
            if (code != null && code.isString() && !code.asString().isBlank()) detectedLanguage = code.asString();
        } else if (langNode != null && langNode.isString() && !langNode.asString().isBlank()) {
            detectedLanguage = langNode.asString();
        }

        Long durationMs = null;
        JsonNode durationNode = root.get("duration");
        if (durationNode != null && durationNode.isNumber()) {
            durationMs = Math.round(durationNode.doubleValue() * 1000);
        }

        return new SpeechToTextResult(text, detectedLanguage, durationMs);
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
        textParts.append(model.startsWith("gpt-") ? "json" : "verbose_json").append(crlf);

        // Duration isn't known reliably before decoding. Auto is valid for short clips too.
        if ("gpt-4o-transcribe-diarize".equals(model)) {
            textParts.append("--").append(boundary).append(crlf)
                    .append("Content-Disposition: form-data; name=\"chunking_strategy\"")
                    .append(crlf).append(crlf).append("auto").append(crlf);
        }

        // language field (optional)
        if (language != null && !language.isBlank()
                && !"auto".equals(language)) {
            textParts.append("--").append(boundary).append(crlf);
            textParts.append("Content-Disposition: form-data; name=\"")
                    .append("gpt-transcribe".equals(model) ? "languages[]" : "language")
                    .append("\"").append(crlf).append(crlf);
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
                                    SpeechToTextConfig config,
                                    boolean allowPrivateNetworks) {
        String base = connection.baseUrl();
        if (base == null || base.isBlank()) base = "https://api.openai.com";
        String url = config.whisperEndpoint() == null || config.whisperEndpoint().isBlank()
                ? base : config.whisperEndpoint();
        String endpoint = url.strip().replaceFirst("/+$", "");
        if (!endpoint.endsWith("/audio/transcriptions")) {
            endpoint += endpoint.endsWith("/v1") ? "/audio/transcriptions" : TRANSCRIPTIONS_PATH;
        }
        try {
            validateEndpointUrl(endpoint, allowPrivateNetworks);
            URI target = URI.create(endpoint);
            if (target.getRawQuery() != null || !sameOrigin(URI.create(base), target)
                    && (connection.credential() != null && !connection.credential().isBlank()
                    || connection.customHeaders() != null && !connection.customHeaders().isEmpty())) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException invalid) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Check the transcription endpoint and provider connection");
        }
        return endpoint;
    }

    private static boolean sameOrigin(URI a, URI b) {
        return b.getScheme().equalsIgnoreCase(a.getScheme())
                && b.getHost().equalsIgnoreCase(a.getHost()) && port(a) == port(b);
    }

    private static int port(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private void validateEndpointUrl(String url,
                                      boolean allowPrivateNetworks) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme();
        if (uri.getHost() == null || scheme == null
                || (!"http".equals(scheme) && !"https".equals(scheme))) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Invalid transcription endpoint URL scheme");
        }
        if (endpointValidator != null) {
            endpointValidator.validate(url, allowPrivateNetworks);
        }
    }

    private static String sanitizeFilename(String name) {
        if (name == null || name.isBlank()) {
            return "audio.webm";
        }
        return name.replaceAll("[\"\\r\\n/\\\\]", "_");
    }

    private static String sanitizeMimeType(String mimeType) {
        String type = mimeType == null ? "" : mimeType.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
        return ALLOWED_MIME_TYPES.contains(type) ? type : "application/octet-stream";
    }

    private static String sanitizeLanguage(String language) {
        if (language == null || language.isBlank()
                || "auto".equals(language)) {
            return null;
        }
        if (!LANGUAGE_PATTERN.matcher(language).matches()) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.UNSUPPORTED_FORMAT,
                    "Use a two-letter language code or auto");
        }
        return language.toLowerCase(Locale.ROOT);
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
