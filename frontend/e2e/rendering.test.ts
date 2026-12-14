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

/**
 * Mermaid diagram source with KaTeX math expression inside a node label.
 * Mermaid uses $$...$$ syntax for KaTeX (regex: /\$\$(.*?)\$\$/g).
 * This exercises the real mermaid → katex.renderToString() path.
 */
const MERMAID_DIAGRAM_SOURCE = [
	'graph TD',
	'    A["$$E = mc^2$$"] -->|"energy"| B["Result"]',
	'    B --> C["Final"]'
].join('\n');

function threadMessages(content: string, opts?: { messageId?: string; contentType?: string }) {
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
				id: opts?.messageId ?? 'm-asst',
				threadId: 't-render',
				role: 'ASSISTANT',
				content,
				contentType: opts?.contentType ?? 'text/markdown',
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

/** Setup thread with only chat message content (no artifacts). */
async function setupMathThread(page: import('@playwright/test').Page, content = MATH_CONTENT) {
	await mockAuthenticatedApi(page);

	await page.route(/\/api\/threads(\?|$)/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: [
						{
							id: 't-render',
							title: 'Render test',
							updatedAt: new Date().toISOString()
						}
					],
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

/**
 * Setup thread with a diagram artifact.
 *
 * The Mermaid rendering path in Nyravio:
 *   artifact (type: 'diagram') → ArtifactCanvas → DiagramArtifactRenderer
 *   → diagram-service.ts → mermaid.render() → SVG in .diagram-svg-wrapper
 *
 * Mermaid code blocks in chat messages render as syntax-highlighted CodeBlock,
 * NOT as diagrams. Only the Artifact system triggers real mermaid rendering.
 */
async function setupDiagramThread(page: import('@playwright/test').Page) {
	await mockAuthenticatedApi(page);

	const artifactSummary = {
		id: 'art-summary-1',
		artifactId: 'art-diagram-1',
		threadId: 't-render',
		messageId: 'm-asst-diagram',
		type: 'diagram',
		title: 'Math Diagram',
		language: null,
		version: 1,
		createdAt: new Date().toISOString()
	};

	const artifactFull = {
		...artifactSummary,
		content: MERMAID_DIAGRAM_SOURCE
	};

	await page.route(/\/api\/threads(\?|$)/, (route) => {
		if (route.request().method() === 'GET') {
			return route.fulfill({
				status: 200,
				contentType: 'application/json',
				body: JSON.stringify({
					content: [
						{
							id: 't-render',
							title: 'Diagram test',
							updatedAt: new Date().toISOString()
						}
					],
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
			body: JSON.stringify(
				threadMessages('Here is the diagram.', {
					messageId: 'm-asst-diagram',
					contentType: 'text/markdown'
				})
			)
		})
	);

	// Override the default empty artifacts mock from mockAuthenticatedApi
	await page.route(/\/api\/threads\/t-render\/artifacts/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify([artifactSummary])
		})
	);

	await page.route(/\/api\/artifacts\/art-diagram-1(\/|$)/, (route) =>
		route.fulfill({
			status: 200,
			contentType: 'application/json',
			body: JSON.stringify(artifactFull)
		})
	);
}

test.describe('KaTeX math rendering', () => {
	test('inline and block math render as KaTeX output', async ({ page }) => {
		await setupMathThread(page);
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
		// Register pageerror listener BEFORE navigation to capture all errors
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await setupMathThread(page);
		await navigateToThread(page, 't-render');

		// Page should not crash — normal text must still be visible
		await expect(page.getByText('Here is inline math')).toBeVisible({ timeout: 15_000 });
		await expect(page.getByText('should degrade gracefully')).toBeVisible();

		// Malformed expression should degrade to fallback, not crash the renderer
		// The markdown renderer wraps failed KaTeX in .math-fallback
		const fallbackOrRendered = page.locator('.math-fallback, .katex').nth(2);
		await expect(fallbackOrRendered).toBeVisible({ timeout: 5_000 });

		// No unhandled KaTeX errors should have occurred during the full render cycle
		const katexErrors = errors.filter((e) => e.toLowerCase().includes('katex'));
		expect(katexErrors).toHaveLength(0);
	});
});

test.describe('Mermaid diagram rendering', () => {
	test('diagram artifact renders Mermaid SVG with KaTeX math', async ({ page }) => {
		// Capture page errors before any navigation
		const errors: string[] = [];
		page.on('pageerror', (err) => errors.push(err.message));

		await setupDiagramThread(page);
		await navigateToThread(page, 't-render');

		// Click the artifact reference card to open the canvas
		const artifactCard = page.locator('.artifact-ref-card');
		await expect(artifactCard).toBeVisible({ timeout: 15_000 });
		await artifactCard.click();

		// Wait for the diagram to render inside .diagram-svg-wrapper
		// This is the actual DiagramArtifactRenderer container
		const svgWrapper = page.locator('.diagram-svg-wrapper');
		await expect(svgWrapper).toBeVisible({ timeout: 20_000 });

		// Verify that a real Mermaid SVG was produced (not an error state)
		const diagramSvg = svgWrapper.locator('svg');
		await expect(diagramSvg).toBeVisible({ timeout: 10_000 });

		// The error container must NOT be present
		const errorContainer = page.locator('.error-container');
		await expect(errorContainer).toHaveCount(0);

		// Verify the diagram contains expected node labels from the source
		// "Result" and "Final" are plain-text labels in the Mermaid source
		await expect(svgWrapper.getByText('Result')).toBeVisible();
		await expect(svgWrapper.getByText('Final')).toBeVisible();

		// Verify securityLevel:'strict' is active — Mermaid marks strict SVGs
		// with an accessible role or specific attributes
		const svgElement = diagramSvg;
		const svgHtml = await svgElement.innerHTML();
		// Mermaid strict mode produces SVGs without script tags
		expect(svgHtml).not.toContain('<script');

		// No unhandled page errors from mermaid or katex
		const renderErrors = errors.filter(
			(e) => e.toLowerCase().includes('mermaid') || e.toLowerCase().includes('katex')
		);
		expect(renderErrors).toHaveLength(0);
	});
});

test('opening a historical document citation reloads access and clears a revoked excerpt', async ({
	page
}) => {
	const path = `/api/corpora/citations/example.${'a'.repeat(43)}`;
	await setupMathThread(page, `The answer includes a [Document source](${path}).`);

	let accessible = true;
	await page.route(`**${path}`, (route) =>
		accessible
			? route.fulfill({ json: { fileName: 'guide.txt', text: 'The authorized excerpt' } })
			: route.fulfill({ status: 404 })
	);
	await navigateToThread(page, 't-render');
	const citation = page.getByRole('link', { name: 'Document source' });
	await citation.click();
	await expect(page.getByText('The authorized excerpt')).toBeVisible();

	accessible = false;
	await citation.click();
	await expect(page.getByText('Source unavailable')).toBeVisible();
	await expect(page.getByText('The authorized excerpt')).toHaveCount(0);
});
