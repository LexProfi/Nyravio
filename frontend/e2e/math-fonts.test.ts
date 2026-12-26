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
import { mockAuthenticatedApi, navigateToThread } from './helpers';

test('history renders inline and display math using local KaTeX web fonts', async ({ page }) => {
	await mockAuthenticatedApi(page);
	const content = String.raw`Inline $\alpha_i^2 + \beta$.
$$
\int_0^1 \frac{x}{2} dx + \begin{pmatrix}a & b \\ c & d\end{pmatrix}
$$`;
	await page.route('**/api/threads/math/messages*', (route) =>
		route.fulfill({
			json: {
				content: [
					{
						id: 'one',
						threadId: 'math',
						role: 'ASSISTANT',
						content,
						createdAt: new Date().toISOString()
					}
				],
				number: 0,
				totalElements: 1,
				totalPages: 1
			}
		})
	);
	await navigateToThread(page, 'math');
	await expect(page.locator('.katex')).toHaveCount(2);
	await expect(page.locator('.katex-display')).toBeVisible();
	const fonts = await page.evaluate(async () => {
		const faces = await document.fonts.load('20px KaTeX_Size3');
		await document.fonts.ready;
		return {
			status: faces.map((f) => f.status),
			urls: performance
				.getEntriesByType('resource')
				.map((e) => e.name)
				.filter((name) => name.includes('KaTeX_Size3'))
		};
	});
	expect(fonts.status).toContain('loaded');
	expect(
		fonts.urls.some(
			(url) => new URL(url).origin === new URL(page.url()).origin && url.endsWith('.woff2')
		)
	).toBe(true);
});
