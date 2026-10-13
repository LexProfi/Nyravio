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
package ai.evacortex.nyravio.admin;

import java.io.Serializable;
import java.util.Objects;

/**
 * Composite primary key for {@link AdminConfigEntry}: tenant + config key.
 */
public class AdminConfigEntryId implements Serializable {

    private String tenantId;
    private String configKey;

    public AdminConfigEntryId() {}

    public AdminConfigEntryId(String tenantId, String configKey) {
        this.tenantId = tenantId;
        this.configKey = configKey;
    }

    public String getTenantId() { return tenantId; }
    public String getConfigKey() { return configKey; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AdminConfigEntryId other)) return false;
        return Objects.equals(tenantId, other.tenantId)
                && Objects.equals(configKey, other.configKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tenantId, configKey);
    }
}
