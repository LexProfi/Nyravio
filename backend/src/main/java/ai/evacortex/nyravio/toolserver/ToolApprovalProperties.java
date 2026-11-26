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

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Configuration for tool approval timeouts and limits.
 *
 * @param approvalTimeoutSeconds seconds to wait for user decision before auto-rejecting
 * @param maxPendingApprovals    maximum in-memory pending approvals before rejecting new requests
 */
@ConfigurationProperties(prefix = "nyravio.tool-approval")
public record ToolApprovalProperties(
        long approvalTimeoutSeconds,
        int maxPendingApprovals) {

    static final long DEFAULT_APPROVAL_TIMEOUT = 300;
    static final int DEFAULT_MAX_PENDING = 10_000;

    @ConstructorBinding
    public ToolApprovalProperties {
        if (approvalTimeoutSeconds <= 0) {
            approvalTimeoutSeconds = DEFAULT_APPROVAL_TIMEOUT;
        }
        if (maxPendingApprovals <= 0) {
            maxPendingApprovals = DEFAULT_MAX_PENDING;
        }
    }
}
