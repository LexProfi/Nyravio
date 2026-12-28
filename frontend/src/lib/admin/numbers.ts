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

export function integer(value: unknown, min = 1, max = 2147483647): number {
	const text = String(value ?? '').trim();
	const n = Number(text);
	if (!/^-?\d+$/.test(text) || !Number.isSafeInteger(n) || n < min || n > max)
		throw new Error(`Enter a whole number between ${min} and ${max}.`);
	return n;
}
