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
package ai.evacortex.nyravio.chat;

import java.util.List;

/** Internal dependencies of the published text. Never exposed in public responses. */
public interface PublicationAccess {
    record Document(String chunk, String version, int length) {}

    List<Document> dependencies(String metadata, String project);

    boolean permitted(String tenant, String owner, String project, List<Document> documents);
}
