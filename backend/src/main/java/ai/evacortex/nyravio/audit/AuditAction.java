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
package ai.evacortex.nyravio.audit;

public enum AuditAction {
    CREATED,
    UPDATED,
    DELETED,
    ENABLED,
    DISABLED,
    ASSIGNED,
    REVOKED,
    ROTATED,
    EXPORTED,
    IMPORTED,
    LOGGED_IN,
    LOGGED_OUT,
    LOGIN_FAILED,
    ACCOUNT_LOCKED,
    ACCOUNT_UNLOCKED,
    PASSWORD_CHANGED,
    ARCHIVED,
    ACCESS_DENIED,
    MFA_ENROLLED,
    MFA_VERIFY_SUCCESS,
    MFA_VERIFY_FAILED,
    RECOVERY_CODE_USED,
    RECOVERY_CODES_REGENERATED,
    DEVICE_TRUSTED,
    DEVICE_REVOKED,
    PASSWORD_RESET_REQUESTED,
    PASSWORD_RESET_CONFIRMED,
    SESSION_REVOKED,
    API_KEY_GENERATED,
    API_KEY_REVOKED,
    REAUTH_FAILED,
    SSO_LOGGED_IN,
    SOFT_DELETED,
    RESTORED,
    FACT_STORED,
    FACT_FORGOTTEN,
    EXTERNAL_TOOL_CALLED,
    PREFERENCES_RESET,
    ADMIN_READ,
    MESSAGE_REACTION_ADDED,
    MESSAGE_REACTION_REMOVED,
    MESSAGE_FEEDBACK_SUBMITTED,
    MESSAGE_EDITED,
    THREAD_SHARED,
    THREAD_SHARE_REVOKED,
    THREAD_PERMANENT_DELETED,
    THREAD_BATCH_ARCHIVED,
    THREAD_BATCH_UNARCHIVED,
    THREAD_BATCH_DELETED,
    TOOL_SERVER_CREATED,
    TOOL_SERVER_UPDATED,
    TOOL_SERVER_DELETED,
    TOOL_SERVER_VERIFIED,
    TOOL_SERVER_HEALTH_CHECKED
}
