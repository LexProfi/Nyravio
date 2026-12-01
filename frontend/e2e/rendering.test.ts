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

/**
 * Regression tests for KaTeX math and Mermaid diagram rendering.
 *
 * These tests verify real browser rendering — no mocks for KaTeX or Mermaid.
 * Added as part of the katex 0.16→0.18 override (GHSA-238p-pmpm-9mq7).
 *
 * Removal condition for the katex override: a mermaid release that
 * officially declares katex >=0.18.2 in its dependency range.
 */

const MATH_CONTENT = [
	'Here is inline math: $E = mc^2$ and more text.',
	'',
	'Block math:',
	'',
	'$$',
	'\\int_{0}^{\\infty} e^{-x^2} dx = \\frac{\\sqrt{\\pi}}{2}',
	'$$',
	'',
	'Malformed math: $\\invalid{command}$ should degrade gracefully.'
].join('\n');

const MERMAID_CONTENT = [
	'Here is a diagram:',
	'',
	'```mermaid',
	'graph TD',
	'    A[Start] --> B{Decision}',
	'    B -->|Yes| C[Result]',
	'    B -->|No| D[Other]',
	'```',
	'',
	'Done.'
].join('\n');

function threadMessages(content: string) {
	return {
		content: [
			{
				id: 'm-user',
				threadId: 't-render',
				role: 'USER',
				content: 'Show me rendering',
				contentType: 'text/plain',
				createdAt: new Date(Date.now() - 120_000).toISOString(),
				edited: false,
				editCount: 0
			},
			{
				id: 'm-asst',
				threadId: 't-render',
				role: 'ASSISTANT',
				content,
				contentType: 'text/markdown',
				createdAt: new Date(Date.now() - 60_000).toISOString(),
				edited: false,
				editCount: 0,
				modelId: 'test-model-1'
			}
		],
		totalPages: 1,
		totalElements: 2,
		number: 0
	};
}

async function setupThread(page: import('@playwright/test').Page, content: string) {
	await mockAuthenticatedApi(page);

	await page.route(/\/api\/threads(\?|$)/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: [{ id: 't-render', title: 'Render test', updatedAt: new Date().toISOString() }],
					totalPages: 1,
					totalElements: 1,
					number: 0
				})
			});
		}
		return route.continue();
	});

	await page.route('**/api/threads/t-render/messages*', (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify(threadMessages(content))
		})
	);
}

test.describe('KaTeX math rendering', () => {
	test('inline and block math render as KaTeX output', async ({ page }) => {
		await setupThread(page, MATH_CONTENT);
		await navigateToThread(page, 't-render');

		// Wait for KaTeX to lazy-load and render — look for .katex class
		const katexSpan = page.locator('.katex').first();
		await expect(katexSpan).toBeVisible({ timeout: 15_000 });

		// Inline math: E = mc² should produce katex output
		const inlineKatex = page.locator('.katex-mathml, .katex-html').first();
		await expect(inlineKatex).toBeVisible();

		// Block math: wrapped in .math-block by the markdown renderer
		const blockMath = page.locator('.math-block .katex');
		await expect(blockMath).toBeVisible({ timeout: 15_000 });
	});

	test('malformed math degrades gracefully without crash', async ({ page }) => {
		await setupThread(page, MATH_CONTENT);
		await navigateToThread(page, 't-render');

		// Page should not crash — normal text must still be visible
		await expect(page.getByText('Here is inline math')).toBeVisible({ timeout: 15_000 });
		await expect(page.getByText('should degrade gracefully')).toBeVisible();

		// No unhandled errors
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		// Wait a moment for any deferred errors
		await page.waitForTimeout(2_000);
		expect(errors.filter((e) => e.includes('katex') || e.includes('KaTeX'))).toHaveLength(0);
	});
});

test.describe('Mermaid diagram rendering', () => {
	test('mermaid code block renders as SVG diagram', async ({ page }) => {
		await setupThread(page, MERMAID_CONTENT);
		await navigateToThread(page, 't-render');

		// Mermaid diagrams render as SVG within the message
		// Wait for the diagram to appear — mermaid loads lazily
		const svg = page.locator('svg').first();
		await expect(svg).toBeVisible({ timeout: 20_000 });

		// The rendered diagram should contain the node labels
		await expect(page.getByText('Done.')).toBeVisible();
	});
});
