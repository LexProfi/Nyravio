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
package ai.evacortex.nyravio.model;

import java.util.function.BiPredicate;

/** Tenant-local routing metadata without provider configuration or credentials. */
public interface ModelConnections {
    record Routes(boolean configured, boolean enabled, BiPredicate<String, String> accepts) {
        public boolean test(String binding, String model) {
            return accepts.test(binding, model);
        }
    }

    Routes availableBindings();

    void validateCapabilities(String binding, java.util.Set<ModelCapability> flags);
}
