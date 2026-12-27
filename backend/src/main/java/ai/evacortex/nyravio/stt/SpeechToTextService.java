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

    public TranscriptionResponse transcribe(MultipartFile audio,
                                             String languageHint) {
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
                resolveAdapter(config.defaultProvider(), config.whisperModel());
        if (adapter == null) {
            throw new SpeechToTextException(
                    SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "No speech-to-text provider is available");
        }

        ProviderConnection connection = connectionResolver
                .resolve(config.defaultProvider())
                .orElseThrow(() -> new SpeechToTextException(
                        SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                        "No provider connection available for "
                                + "speech-to-text"));

        if (Boolean.TRUE.equals(connection.managedCredential())) {
            throw new SpeechToTextException(SpeechToTextException.ErrorCode.PROVIDER_UNAVAILABLE,
                    "Speech-to-text needs a separate connection without managed chat credentials");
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

        log.info("Transcription completed: {} chars, language={}",
                result.text() != null ? result.text().length() : 0,
                result.detectedLanguage());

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
        if (filename == null || !filename.contains(".")) {
            String contentType = audio.getContentType();
            if (contentType == null || !contentType.startsWith("audio/")) {
                throw new SpeechToTextException(
                        SpeechToTextException.ErrorCode.UNSUPPORTED_FORMAT,
                        "Cannot determine audio format. Allowed: "
                                + String.join(", ",
                                        config.allowedFormats()));
            }
        } else {
            String ext = filename
                    .substring(filename.lastIndexOf('.') + 1)
                    .toLowerCase(Locale.ROOT);
            if (!config.allowedFormats().contains(ext)) {
                throw new SpeechToTextException(
                        SpeechToTextException.ErrorCode.UNSUPPORTED_FORMAT,
                        "Unsupported audio format: " + ext
                                + ". Allowed: "
                                + String.join(", ",
                                        config.allowedFormats()));
            }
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

    private SpeechToTextProviderAdapter resolveAdapter(
            String providerName, String modelId) {
        for (SpeechToTextProviderAdapter adapter : adapters) {
            if (adapter.providerName().equals(providerName)
                    && adapter.supports(modelId)) {
                return adapter;
            }
        }
        for (SpeechToTextProviderAdapter adapter : adapters) {
            if (adapter.providerName().equals(providerName)) {
                return adapter;
            }
        }
        return null;
    }
}
