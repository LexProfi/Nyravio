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
package ai.evacortex.nyravio.toolserver;

/**
 * Trust levels for personal tool server tool calls.
 * Determines how frequently user approval is required.
 */
public enum TrustLevel {

    /** Prompt user for approval on every invocation. */
    ASK,

    /**
     * First invocation in a conversation requires approval;
     * subsequent invocations in the same conversation are
     * auto-approved. Trust resets on new conversation.
     */
    SESSION,

    /** Permanent pre-approval until explicitly revoked. */
    ALWAYS
}
