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
package ai.evacortex.nyravio.memory;

import java.util.List;

/** Evidence for disclosure, independent of the provenance of stored assertions. */
public record RecallResult(Status status, List<UserFact> facts) {
    public enum Status { SUPPORTED, POTENTIAL, AMBIGUOUS, NO_MATCH, UNAVAILABLE }

    public RecallResult {
        facts = List.copyOf(facts);
        if ((status == Status.SUPPORTED) == facts.isEmpty()) {
            throw new IllegalArgumentException("Only supported results can disclose facts");
        }
    }

    static RecallResult empty(Status status) {
        return new RecallResult(status, List.of());
    }

    static RecallResult ranked(List<UserFact> facts, int withheld) {
        if (!facts.isEmpty()) return new RecallResult(Status.SUPPORTED, facts);
        return empty(withheld == 0 ? Status.NO_MATCH : withheld == 1 ? Status.POTENTIAL : Status.AMBIGUOUS);
    }
}
