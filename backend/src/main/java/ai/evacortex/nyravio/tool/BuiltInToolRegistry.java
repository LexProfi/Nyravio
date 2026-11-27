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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.llm.ToolDefinition;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class BuiltInToolRegistry {

    private final Map<String, BuiltInToolHandler> handlers;
    private final List<ToolDefinition> definitions;

    public BuiltInToolRegistry(List<BuiltInToolHandler> handlerBeans) {
        Map<String, BuiltInToolHandler> map = new LinkedHashMap<>();
        for (BuiltInToolHandler handler : handlerBeans) {
            String name = handler.toolName();
            if (map.containsKey(name)) {
                throw new IllegalStateException(
                        "Duplicate built-in tool handler for name '"
                                + name + "'");
            }
            map.put(name, handler);
        }
        this.handlers = Collections.unmodifiableMap(map);
        this.definitions = handlers.values().stream()
                .filter(BuiltInToolHandler::isAvailable)
                .map(BuiltInToolHandler::toolDefinition)
                .toList();
    }

    public Optional<BuiltInToolHandler> handler(String toolName) {
        return Optional.ofNullable(handlers.get(toolName));
    }

    public List<ToolDefinition> toolDefinitions() {
        return definitions;
    }

    public boolean isRegistered(String toolName) {
        return handlers.containsKey(toolName);
    }

    int size() {
        return handlers.size();
    }
}
