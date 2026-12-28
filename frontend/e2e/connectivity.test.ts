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
import { expect, test } from '@playwright/test';
import { mockAuthenticatedApi } from './helpers';

test('offline health probes never reuse a cached success', async ({ page, context }) => {
	await mockAuthenticatedApi(page);
	await page.goto('/');
	await page.waitForFunction(() => navigator.serviceWorker.controller !== null);
	await page.evaluate(async () => {
		const cache = await caches.open('previous-health-response');
		await cache.put('/health/live', new Response('old success'));
	});
	await context.setOffline(true);
	await expect(page.getByText(/You are offline/)).toBeVisible();
	const healthy = await page.evaluate(async () =>
		fetch('/health/live').then(
			(r) => r.ok,
			() => false
		)
	);
	expect(healthy).toBe(false);
	let status = 503;
	await page.route('**/health/live', (route) => route.fulfill({ status, body: '{}' }));
	await context.setOffline(false);
	await expect(page.getByText(/Connection to the server lost/)).toBeVisible();
	await context.setOffline(true);
	await expect(page.getByText(/You are offline/)).toBeVisible();
	status = 200;
	await context.setOffline(false);
	await expect(page.getByText('Back online')).toBeVisible();
	await expect(page.getByText(/You are offline|Connection to the server lost/)).toHaveCount(0);
});
