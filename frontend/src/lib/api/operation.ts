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

export interface OperationContext {
	readonly operationIdentity: string;
	readonly resourceIdentity?: string;
	readonly selectionGeneration?: number;
	readonly sessionSignal: AbortSignal;
	readonly signal: AbortSignal;
	readonly deadline?: number;
	isValid(): boolean;
	abort(): void;
}

interface SessionRef {
	isValid(): boolean;
	readonly signal: AbortSignal;
}

export function beginOperation(
	session: SessionRef,
	opts?: {
		resourceIdentity?: string;
		selectionGeneration?: number;
		callerSignal?: AbortSignal;
		deadline?: number;
	}
): OperationContext {
	const controller = new AbortController();
	const signals: AbortSignal[] = [session.signal, controller.signal];
	if (opts?.callerSignal) signals.push(opts.callerSignal);

	return {
		operationIdentity: crypto.randomUUID(),
		resourceIdentity: opts?.resourceIdentity,
		selectionGeneration: opts?.selectionGeneration,
		sessionSignal: session.signal,
		signal: AbortSignal.any(signals),
		deadline: opts?.deadline,
		isValid: () => session.isValid(),
		abort: () => controller.abort()
	};
}

/**
 * Generates a unique operation ID for idempotent mutation requests.
 * The ID is sent as {@code X-Idempotency-Key} so the backend can
 * deduplicate retried or replayed writes.
 */
export function generateOperationId(): string {
	return crypto.randomUUID();
}

export const IDEMPOTENCY_HEADER = 'X-Idempotency-Key';
