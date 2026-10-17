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
package ai.evacortex.nyravio.llm;

public final class ResponseAccumulator {

    private final StringBuilder content = new StringBuilder();
    private StreamEvent.UsageReport usageReport;
    private StreamEvent.FinishEvent finishEvent;

    public void observe(StreamEvent event) {
        switch (event) {
            case StreamEvent.ContentDelta delta -> {
                if (delta.text() != null) {
                    content.append(delta.text());
                }
            }
            case StreamEvent.UsageReport report ->
                    this.usageReport = report;
            case StreamEvent.FinishEvent finish ->
                    this.finishEvent = finish;
            default -> {}
        }
    }

    public String getContent() {
        return content.isEmpty() ? null : content.toString();
    }

    public boolean hasContent() {
        return !content.isEmpty();
    }

    public StreamEvent.UsageReport getUsageReport() {
        return usageReport;
    }

    public FinishReason getFinishReason() {
        return finishEvent != null ? finishEvent.reason() : null;
    }

    public Integer getOutputTokens() {
        return usageReport != null ? usageReport.outputTokens() : null;
    }
}
