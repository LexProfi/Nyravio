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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ToolCallResultTest {

    @Test
    void successCarriesContent() {
        var result = new ToolCallResult.Success("c1", "fn", "result");

        assertThat(result.content()).isEqualTo("result");
    }

    @Test
    void failureCarriesErrorMessage() {
        var result = new ToolCallResult.Failure("c1", "fn", "oops");

        assertThat(result.errorMessage()).isEqualTo("oops");
    }

    @Test
    void commonAccessorsOnSuccess() {
        var result = new ToolCallResult.Success("c1", "fn", "r");

        assertThat(result.toolCallId()).isEqualTo("c1");
        assertThat(result.toolName()).isEqualTo("fn");
    }

    @Test
    void commonAccessorsOnFailure() {
        var result = new ToolCallResult.Failure("c2", "fn2", "err");

        assertThat(result.toolCallId()).isEqualTo("c2");
        assertThat(result.toolName()).isEqualTo("fn2");
    }

    @Test
    void exhaustiveSwitchCoversAll() {
        ToolCallResult success = new ToolCallResult.Success("c1", "fn", "ok");
        ToolCallResult failure = new ToolCallResult.Failure("c2", "fn2", "bad");
        ToolCallResult denied = new ToolCallResult.Denied("c4", "fn4", "policy");
        ToolCallResult sideEffect = new ToolCallResult.SideEffectAck("c3", "fn3");

        String successLabel = switch (success) {
            case ToolCallResult.Success s -> "success";
            case ToolCallResult.Failure f -> "failure";
            case ToolCallResult.Denied d -> "denied";
            case ToolCallResult.SideEffectAck a -> "side_effect";
            case ToolCallResult.ApprovalPending ap -> "approval_pending";
        };
        String failureLabel = switch (failure) {
            case ToolCallResult.Success s -> "success";
            case ToolCallResult.Failure f -> "failure";
            case ToolCallResult.Denied d -> "denied";
            case ToolCallResult.SideEffectAck a -> "side_effect";
            case ToolCallResult.ApprovalPending ap -> "approval_pending";
        };
        String deniedLabel = switch (denied) {
            case ToolCallResult.Success s -> "success";
            case ToolCallResult.Failure f -> "failure";
            case ToolCallResult.Denied d -> "denied";
            case ToolCallResult.SideEffectAck a -> "side_effect";
            case ToolCallResult.ApprovalPending ap -> "approval_pending";
        };
        String sideEffectLabel = switch (sideEffect) {
            case ToolCallResult.Success s -> "success";
            case ToolCallResult.Failure f -> "failure";
            case ToolCallResult.Denied d -> "denied";
            case ToolCallResult.SideEffectAck a -> "side_effect";
            case ToolCallResult.ApprovalPending ap -> "approval_pending";
        };

        assertThat(successLabel).isEqualTo("success");
        assertThat(failureLabel).isEqualTo("failure");
        assertThat(deniedLabel).isEqualTo("denied");
        assertThat(sideEffectLabel).isEqualTo("side_effect");
    }

    @Test
    void sideEffectAckAccessors() {
        var result = new ToolCallResult.SideEffectAck("c3", "fn3");

        assertThat(result.toolCallId()).isEqualTo("c3");
        assertThat(result.toolName()).isEqualTo("fn3");
    }

    @Test
    void recordEquality() {
        var success1 = new ToolCallResult.Success("c1", "fn", "r");
        var success2 = new ToolCallResult.Success("c1", "fn", "r");
        var failure = new ToolCallResult.Failure("c1", "fn", "r");

        assertThat(success1).isEqualTo(success2);
        assertThat(success1).isNotEqualTo(failure);
    }
}
