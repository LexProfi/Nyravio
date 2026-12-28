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
public record RecallResult(Status status, List<UserFact> facts, MemoryVectorService.Encoding encoding) {
    public enum Status { SUPPORTED, CORROBORATED, POTENTIAL, AMBIGUOUS, NO_MATCH, UNAVAILABLE }

    public RecallResult(Status status, List<UserFact> facts) {
        this(status, facts, MemoryVectorService.Encoding.NOT_REQUIRED);
    }

    RecallResult withEncoding(MemoryVectorService.Encoding outcome) {
        return new RecallResult(status, facts, outcome);
    }

    public boolean degraded() {
        return switch (encoding) {
            case SUCCESS, NOT_REQUIRED -> false;
            default -> true;
        };
    }

    public RecallResult {
        facts = List.copyOf(facts);
        if ((status == Status.SUPPORTED || status == Status.CORROBORATED) == facts.isEmpty()) {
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
