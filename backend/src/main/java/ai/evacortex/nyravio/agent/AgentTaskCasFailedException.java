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
package ai.evacortex.nyravio.agent;

/**
 * Thrown when a CAS (compare-and-swap) state transition on an agent task
 * fails because the task's state or generation did not match the expected
 * values. This typically indicates a concurrent modification — e.g., a
 * cancel racing with natural completion.
 */
public class AgentTaskCasFailedException extends RuntimeException {

    private final String taskId;

    public AgentTaskCasFailedException(String taskId, String message) {
        super(message);
        this.taskId = taskId;
    }

    public String getTaskId() {
        return taskId;
    }
}
