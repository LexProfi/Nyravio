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

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.llm.ProviderConnection;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class SpeechToTextService {

    private static final Logger log =
            LoggerFactory.getLogger(SpeechToTextService.class);

    private final List<SpeechToTextProviderAdapter> adapters;
    private final SttConnectionResolver connectionResolver;
    private final AdminConfigService adminConfigService;

    public SpeechToTextService(
            List<SpeechToTextProviderAdapter> adapters,
            SttConnectionResolver connectionResolver,
            AdminConfigService adminConfigService) {
        this.adapters = adapters;
        this.connectionResolver = connectionResolver;
        this.adminConfigService = adminConfigService;
    }

    SpeechToTextConfig settings() {
        return SpeechToTextConfig.resolve(adminConfigService);
    }

    boolean available(SpeechToTextConfig config) {
        return config.enabled() && resolveAdapter(config) != null
                && connectionResolver.resolve(config).filter(c -> eligible(c, config)).isPresent();
    }

    private boolean eligible(ProviderConnection connection, SpeechToTextConfig config) {
        return !Boolean.TRUE.equals(connection.managedCredential())
                && connection.authStrategy() != ai.evacortex.nyravio.llm.AuthStrategy.MCP_OAUTH
                && connection.allowsModel(config.whisperModel())
                && (connection.authStrategy() == ai.evacortex.nyravio.llm.AuthStrategy.NONE
                || connection.credential() != null && !connection.credential().isBlank());
    }

    public TranscriptionResponse transcribe(MultipartFile audio,
                                             String languageHint, String destination, String tenant) {
        SpeechToTextConfig config = SpeechToTextConfig.resolve(
                adminConfigService);

        if (!config.enabled()) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.DISABLED,
                    "Speech-to-text is not enabled");
        }

        validateFile(audio, config);

        String effectiveLanguage = resolveLanguage(languageHint, config);

        SpeechToTextProviderAdapter adapter =
                resolveAdapter(config);
        if (adapter == null) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "No speech-to-text provider is available");
        }

        ProviderConnection connection = connectionResolver
                .resolve(config)
                .orElseThrow(() -> new SpeechToTextException(
                        SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                        "No provider connection available for "
                                + "speech-to-text"));

        if (!eligible(connection, config)) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Check the speech-to-text connection and allowed models");
        }
        if (!config.destination(tenant).equals(destination)) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Transcription destination changed. Reload before recording again.");
        }
        byte[] audioData;
        try {
            audioData = audio.getBytes();
        } catch (IOException e) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.TRANSCRIPTION_FAILED,
                    "Failed to read uploaded audio data", e);
        }

        String filename = audio.getOriginalFilename();
        String mimeType = audio.getContentType();

        SpeechToTextRequest request = new SpeechToTextRequest(
                audioData, filename, mimeType, effectiveLanguage, connection);

        SpeechToTextResult result = adapter.transcribe(request, config);

        log.debug("Transcription completed");

        return new TranscriptionResponse(
                result.text(),
                result.detectedLanguage(),
                result.durationMs());
    }

    private void validateFile(MultipartFile audio,
                               SpeechToTextConfig config) {
        if (audio.isEmpty()) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.UNSUPPORTED_FORMAT,
                    "Audio file is empty");
        }

        long maxBytes = (long) config.maxFileSizeMb() * 1024 * 1024;
        if (audio.getSize() > maxBytes) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.AUDIO_TOO_LARGE,
                    "Audio file exceeds maximum size of "
                            + config.maxFileSizeMb() + " MB");
        }

        String filename = audio.getOriginalFilename();
        int dot = filename == null ? -1 : filename.lastIndexOf('.');
        String ext = dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (ext.isEmpty() || !SpeechToTextConfig.DEFAULT_ALLOWED_FORMATS.contains(ext)
                || config.allowedFormats().stream().noneMatch(ext::equalsIgnoreCase)) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.UNSUPPORTED_FORMAT,
                    "Unsupported audio format. Allowed: " + String.join(", ", config.allowedFormats()));
        }
    }

    private String resolveLanguage(String languageHint,
                                    SpeechToTextConfig config) {
        if (languageHint != null && !languageHint.isBlank()
                && !"auto".equals(languageHint)) {
            return languageHint;
        }
        String configLanguage = config.defaultLanguage();
        if (configLanguage != null && !configLanguage.isBlank()
                && !"auto".equals(configLanguage)) {
            return configLanguage;
        }
        return null;
    }

    private SpeechToTextProviderAdapter resolveAdapter(SpeechToTextConfig config) {
        return adapters.stream().filter(a -> a.providerName().equals(config.defaultProvider()))
                .filter(a -> a.supports(config.whisperModel(), config.whisperEndpoint()))
                .findFirst().orElse(null);
    }
}
