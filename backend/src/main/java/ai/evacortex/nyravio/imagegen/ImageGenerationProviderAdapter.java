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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.llm.ProviderConnection;
import java.util.List;

public interface ImageGenerationProviderAdapter {

    String providerName();

    boolean supports(String modelId);

    List<String> supportedSizes();

    ImageGenerationResult generate(ImageGenerationRequest request,
                                   ProviderConnection connection);
}
