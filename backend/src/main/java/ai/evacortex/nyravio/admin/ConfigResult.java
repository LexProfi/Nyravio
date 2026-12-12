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

/**
 * Tri-state result for configuration reads, distinguishing between
 * a present value, a genuinely absent key, and an infrastructure failure.
 *
 * <p>Consumers that govern safety-critical behavior must inspect the
 * result variant: {@link Unavailable} must never be silently treated
 * as {@link Absent} — doing so would convert an infrastructure failure
 * into permissive defaults.
 *
 * @param <T> the value type (typically {@code JsonNode})
 */
public sealed interface ConfigResult<T> {

    /** The key exists and was successfully read. */
    record Loaded<T>(T value) implements ConfigResult<T> {}

    /** The key does not exist in the store (normal empty state). */
    record Absent<T>() implements ConfigResult<T> {}

    /**
     * The store could not be reached or the read failed for an
     * infrastructure reason. Contains a diagnostic reason safe
     * to log (never includes secret material).
     */
    record Unavailable<T>(String reason) implements ConfigResult<T> {}
}
