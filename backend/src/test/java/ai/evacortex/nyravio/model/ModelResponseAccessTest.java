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

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ModelResponseAccessTest {
    @Test
    void hidesAdministrativeRoutingAndMetadataFromReaders() {
        var model = new RegisteredModel("tenant", "owner", "Studio", "chat");
        model.setProviderConnectionId("7");
        model.setParameterOverrides("legacy");
        model.setMetadata("private");
        model.setAccessGroupIds("groups");
        var user = ModelResponse.from(model, false, null);
        assertEquals("Studio", user.displayName());
        assertNull(user.providerConnectionId());
        assertNull(user.parameterOverrides());
        assertNull(user.metadata());
        assertNull(user.accessGroupIds());
        assertEquals("7", ModelResponse.from(model).providerConnectionId());
    }
}
