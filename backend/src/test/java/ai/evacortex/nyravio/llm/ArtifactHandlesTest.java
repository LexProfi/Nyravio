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

import static org.assertj.core.api.Assertions.assertThat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.artifact.ArtifactService.RevisionConflict;
import ai.evacortex.nyravio.llm.MessageEntry.CanvasRange;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ArtifactHandlesTest {
    private final ArtifactHandles handles = new ArtifactHandles(Map.of("doc", "handle"));

    private void dispatch(CanvasRange... pages) {
        var source = new MessageEntry(LlmRole.USER, "body", null, null, null, null, null, null, List.of(pages));
        handles.resolve(new StreamEvent.ValidatedAuxEvent(Map.of(), List.of(source)));
        if (handles.identifier("handle") == null) handles.resolve(new StreamEvent.ArtifactEvent("doc", "code", null, null, null, null));
    }

    @Test void onlyCompleteContiguousSourceInFinalRequestAllowsReplacement() {
        var first = new CanvasRange("doc", 3, 0, 8, 12, false);
        var last = new CanvasRange("doc", 3, 8, 12, 12, false);
        dispatch(first, last);
        assertThat(handles.baseVersion("handle")).isEqualTo(3);
        dispatch(last);
        assertThatThrownBy(() -> handles.baseVersion("handle")).isInstanceOf(RevisionConflict.class);
        dispatch(first, new CanvasRange("doc", 3, 9, 12, 12, false));
        assertThatThrownBy(() -> handles.baseVersion("handle")).isInstanceOf(RevisionConflict.class);
        dispatch(new CanvasRange("doc", 4, 0, 12, 12, false));
        assertThatThrownBy(() -> handles.baseVersion("handle")).isInstanceOf(RevisionConflict.class);
    }

    @Test void evenCompleteHistoricalSelectionsAreReadOnly() {
        dispatch(new CanvasRange("doc", 2, 0, 8, 8, true));
        assertThatThrownBy(() -> handles.baseVersion("handle")).isInstanceOf(RevisionConflict.class);
    }
}
