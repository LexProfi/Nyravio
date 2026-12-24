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
package ai.evacortex.nyravio.context;

import ai.evacortex.nyravio.chat.ThreadNotFoundException;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.model.ModelService;
import ai.evacortex.nyravio.preferences.UserPreferencesService;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Static source metadata only. Dynamic evidence is selected later, for a specific turn. */
@RestController
record InstructionSourcesController(ThreadService threads, ModelService models, ProjectAccessPolicy projects,
                                    SystemPromptProvider prompts, UserPreferencesService preferences) {

    @GetMapping("/api/threads/{id}/instruction-sources")
    ResponseEntity<InstructionPlan.Summary> sources(@PathVariable String id, @RequestParam(required = false) String modelId,
                                    HttpServletRequest request) {
        var claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) return ResponseEntity.status(401).build();
        var tenant = claims.tenantId();
        var user = claims.subject();
        var thread = threads.getThread(id, tenant, user);
        var project = thread.getProjectId();
        if (project != null && !projects.canAccess(tenant, user, project)) throw new ThreadNotFoundException();
        var config = prompts.configuration();
        var mode = prompts.composition(config, thread.getSystemPromptOverride());
        var model = modelId == null || modelId.isBlank() ? null
                : models.getModel(modelId, tenant, user, claims.role());
        var personal = preferences.isCustomInstructionsEnabled(tenant)
                ? preferences.getPreferences(tenant, user).map(p -> p.getCustomInstructions()).orElse(null) : null;
        var summary = mode.describe(prompts.extractText(config, "policy"),
                prompts.extractText(config, SystemPromptProvider.CONFIG_FIELD_DEFAULT),
                model == null ? null : ai.evacortex.nyravio.model.PromptProfile.resolve(model),
                model == null || model.getPromptProfile() == null ? null : model.getPromptProfile().preview().label(),
                personal, prompts.readProjectPrompt(project, tenant));
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(summary);
    }
}
