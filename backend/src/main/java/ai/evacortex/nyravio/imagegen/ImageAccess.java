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

import ai.evacortex.nyravio.chat.PublicationAccess;
import ai.evacortex.nyravio.chat.ThreadNotFoundException;
import ai.evacortex.nyravio.chat.ThreadService;
import java.util.Collection;
import java.util.Objects;
import org.springframework.stereotype.Service;

@Service
class ImageAccess {
    private final ThreadService threads;
    private final PublicationAccess sources;

    ImageAccess(ThreadService threads, PublicationAccess sources) {
        this.threads = threads;
        this.sources = sources;
    }

    void require(String threadId, String tenant, String user, Collection<String> metadata) {
        var thread = threads.getThread(threadId, tenant, user);
        if (!threads.canAccessProject(thread)) throw new ThreadNotFoundException();
        var dependencies = metadata.stream().filter(Objects::nonNull).distinct()
                .flatMap(value -> sources.dependencies(value, thread.getProjectId()).stream())
                .distinct().limit(501).toList();
        if (dependencies.size() > 500 || !dependencies.isEmpty()
                && !sources.permitted(tenant, user, thread.getProjectId(), dependencies)) throw new ThreadNotFoundException();
    }
}
