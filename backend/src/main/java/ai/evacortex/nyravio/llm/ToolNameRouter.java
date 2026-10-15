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
package ai.evacortex.nyravio.llm;

/**
 * Parses qualified tool names into server prefix and local name.
 * Spec §3.6: split on the <b>last</b> occurrence of the separator
 * so that server identifiers containing the separator are handled
 * correctly.
 */
public final class ToolNameRouter {

    public static final String SEPARATOR = "::";

    private ToolNameRouter() {}

    public record ParsedName(String serverPrefix, String localName) {
        public boolean isExternal() {
            return serverPrefix != null;
        }
    }

    public static ParsedName parse(String qualifiedName) {
        if (qualifiedName == null) {
            return new ParsedName(null, null);
        }
        int lastSep = qualifiedName.lastIndexOf(SEPARATOR);
        if (lastSep < 0) {
            return new ParsedName(null, qualifiedName);
        }
        return new ParsedName(
                qualifiedName.substring(0, lastSep),
                qualifiedName.substring(
                        lastSep + SEPARATOR.length()));
    }

    public static String qualify(String serverPrefix,
                                 String localName) {
        return serverPrefix + SEPARATOR + localName;
    }
}
