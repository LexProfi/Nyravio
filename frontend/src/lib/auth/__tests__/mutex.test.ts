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

import { describe, it, expect } from 'vitest';
import { createMutex } from '../mutex';

describe('createMutex', () => {
	it('executes tasks sequentially', async () => {
		const mutex = createMutex();
		const order: number[] = [];
		let resolveFirst: () => void;

		const firstTask = mutex.request(
			() =>
				new Promise<void>((resolve) => {
					resolveFirst = resolve;
					order.push(1);
				})
		);

		const secondTask = mutex.request(async () => {
			order.push(2);
		});

		// Second task should not have started yet
		await Promise.resolve();
		expect(order).toEqual([1]);

		resolveFirst!();
		await firstTask;
		await secondTask;

		expect(order).toEqual([1, 2]);
	});

	it('returns task result', async () => {
		const mutex = createMutex();
		const result = await mutex.request(async () => 42);
		expect(result).toBe(42);
	});

	it('propagates task errors', async () => {
		const mutex = createMutex();
		await expect(
			mutex.request(async () => {
				throw new Error('task failed');
			})
		).rejects.toThrow('task failed');
	});

	it('does not poison chain after task error', async () => {
		const mutex = createMutex();

		// First task fails
		await mutex
			.request(async () => {
				throw new Error('failure');
			})
			.catch(() => {});

		// Second task should still work
		const result = await mutex.request(async () => 'success');
		expect(result).toBe('success');
	});

	it('serializes many concurrent tasks', async () => {
		const mutex = createMutex();
		const order: number[] = [];
		const resolvers: (() => void)[] = [];

		const tasks = Array.from({ length: 5 }, (_, i) =>
			mutex.request(
				() =>
					new Promise<void>((resolve) => {
						resolvers.push(resolve);
						order.push(i);
					})
			)
		);

		// Only the first should have started
		await Promise.resolve();
		expect(order).toEqual([0]);

		// Resolve them one by one
		for (let i = 0; i < 5; i++) {
			resolvers[i]();
			await tasks[i];
			if (i < 4) {
				await Promise.resolve();
				expect(order.length).toBe(i + 2);
			}
		}

		expect(order).toEqual([0, 1, 2, 3, 4]);
	});
});
