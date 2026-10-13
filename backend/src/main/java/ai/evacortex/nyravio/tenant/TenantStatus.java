/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.tenant;

public enum TenantStatus {
    PROVISIONING,
    ACTIVE,
    SUSPENDED,
    MIGRATION_FAILED,
    DEPROVISIONING,
    ARCHIVED
}
