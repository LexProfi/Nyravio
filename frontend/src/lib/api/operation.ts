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

/**
 * Generates a unique operation ID for idempotent mutation requests.
 * The ID is sent as {@code X-Idempotency-Key} so the backend can
 * deduplicate retried or replayed writes.
 */
export function generateOperationId(): string {
	return crypto.randomUUID();
}

export const IDEMPOTENCY_HEADER = 'X-Idempotency-Key';
