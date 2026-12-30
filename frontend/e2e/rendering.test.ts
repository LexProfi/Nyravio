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
import { readFile } from 'node:fs/promises';
import { expect, test, type Locator, type Page } from '@playwright/test';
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
				id: opts?.messageId ?? 'm-asst',
				threadId: 't-render',
				role: 'ASSISTANT',
				content,
				contentType: opts?.contentType ?? 'text/markdown',
				createdAt: new Date(Date.now() - 60_000).toISOString(),
				edited: false,
				editCount: 0,
				modelId: 'test-model-1'
			},
			{
				id: 'm-user',
				threadId: 't-render',
				role: 'USER',
				content: 'Show me rendering',
				contentType: 'text/plain',
				createdAt: new Date(Date.now() - 120_000).toISOString(),
				edited: false,
				editCount: 0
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

async function setupArtifactThread(
	page: import('@playwright/test').Page,
	type = 'diagram',
	content = MERMAID_DIAGRAM_SOURCE,
	titles?: string[],
	reply = 'Here is the diagram.',
	version = 1
) {
	await mockAuthenticatedApi(page);
	await page.route('**/api/folders', (r) => r.fulfill({ json: [] }));

	const artifactSummary = {
		id: 'art-summary-1',
		artifactId: 'art-diagram-1',
		threadId: 't-render',
		messageId: 'm-asst-diagram',
		type,
		title: 'Math Diagram',
		language: null,
		version,
		createdAt: new Date().toISOString()
	};

	const artifactFull = {
		...artifactSummary,
		content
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
				threadMessages(reply, {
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
			body: JSON.stringify(
				titles?.map((title, i) => ({
					...artifactSummary,
					id: 'item-' + i,
					artifactId: i === 0 ? artifactSummary.artifactId : 'item-' + i,
					title
				})) ?? [artifactSummary]
			)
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

function browserErrors(page: Page) {
	const errors: string[] = [];
	page.on('pageerror', (err) => errors.push(err.message));
	page.on('console', (msg) => {
		if (msg.type() === 'error') errors.push(msg.text());
	});
	return errors;
}

async function verifyDiagram(image: Locator, labels: string[], edges: number) {
	await expect(image).toBeVisible({ timeout: 20000 });
	const result = await image.evaluate(async (el: HTMLImageElement) => {
		await el.decode();
		const prefix = 'data:image/svg+xml;charset=utf-8,';
		const url = el.currentSrc;
		if (!url.startsWith(prefix)) throw Error('Expected isolated SVG');
		const source = decodeURIComponent(url.slice(prefix.length));
		// Read the same image as an inert XML document without inserting markup into the page.
		const doc = await new Promise<Document>((resolve, reject) => {
			const request = new XMLHttpRequest();
			request.open('GET', url);
			request.responseType = 'document';
			request.onload = () => {
				if (request.responseXML) resolve(request.responseXML);
				else reject(new Error('Invalid SVG document'));
			};
			request.onerror = () => reject(new Error('Cannot read SVG image'));
			request.send();
		});
		const svg = doc.documentElement;
		const unsafe =
			doc.querySelector('parsererror,script,foreignObject,image,iframe,animate,set,a,use') ||
			Array.from(doc.querySelectorAll('*')).some((n) =>
				Array.from(n.attributes).some((a) => /^on|href$/i.test(a.name))
			) ||
			/@import|url\(/i.test(source.replace(/url\(\s*['"]?#[\w:.-]+['"]?\s*\)/gi, ''));
		return {
			decoded: el.naturalWidth > 0 && el.naturalHeight > 0,
			unsafe: !!unsafe,
			root: svg.localName,
			namespace: svg.namespaceURI,
			labels: Array.from(doc.querySelectorAll('text'), (t) => t.textContent).join(' '),
			shapes: doc.querySelectorAll('rect,polygon,circle,ellipse,path[d]').length,
			edges: doc.querySelectorAll(
				'path[marker-end],line[marker-end],path[marker-start],line[marker-start]'
			).length
		};
	});
	expect(result.decoded).toBe(true);
	expect(result.root).toBe('svg');
	expect(result.namespace).toBe('http://www.w3.org/2000/svg');
	expect(result.unsafe).toBe(false);
	expect(result.shapes).toBeGreaterThanOrEqual(labels.length);
	expect(result.edges).toBeGreaterThanOrEqual(edges);
	for (const label of labels) expect(result.labels).toContain(label);
	expect(result.labels).not.toContain('$$');
}

test('a compact state diagram fits in the message without nested scrolling', async ({ page }) => {
	await setupMathThread(
		page,
		[
			'```mermaid',
			'stateDiagram-v2',
			'[*] --> Ready',
			'Ready --> Running: start',
			'Running --> Done: finish',
			'Done --> [*]',
			'```'
		].join('\n')
	);
	await navigateToThread(page, 't-render');
	const diagram = page.locator('.inline-visual img');
	await verifyDiagram(diagram, ['Ready', 'Running', 'Done', 'start', 'finish'], 4);
	const preview = page.locator('.inline-visual .preview');
	expect(await preview.evaluate((el) => el.scrollHeight - el.clientHeight)).toBeLessThanOrEqual(1);
});

test('wide diagrams zoom within the message and return to fit on a phone', async ({ page }) => {
	await page.setViewportSize({ width: 360, height: 800 });
	await setupMathThread(
		page,
		'```mermaid\nflowchart LR\nA[Gateway] --> B[Order queue] --> C[Worker] --> D[Inventory]\n```'
	);
	await navigateToThread(page, 't-render');
	const preview = page.locator('.inline-visual .preview');
	const diagram = preview.locator('img');
	await verifyDiagram(diagram, ['Gateway', 'Order queue', 'Worker', 'Inventory'], 3);
	const overflow = () => preview.evaluate((el) => el.scrollWidth - el.clientWidth);
	expect(await overflow()).toBe(0);
	await page.getByRole('button', { name: 'Zoom in on diagram' }).press('Enter');
	await expect.poll(overflow).toBeGreaterThan(0);
	expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(360);
	await preview.evaluate((el) => (el.scrollLeft = el.scrollWidth));
	await diagram.click();
	await expect.poll(overflow).toBe(0);
});

test.describe('Mermaid diagram rendering', () => {
	for (const [name, source, labels, edges] of [
		['KaTeX math', MERMAID_DIAGRAM_SOURCE, ['E=mc²', 'Result', 'Final', 'energy'], 2],
		[
			'Unicode labels',
			'flowchart LR\nA["R&D"] --> B["Sales & Marketing"] --> C["x < y"] --> D["Данные"]',
			['R&D', 'Sales & Marketing', 'x < y', 'Данные'],
			3
		],
		[
			'nested node shapes and edge labels',
			'flowchart TD\nA(R&D) -->|R&D| B{Sales & Marketing}\nB -- Отдел & Маркетинг --> C((R&D))\nC --> D([Анализ & отчёт]) --> E{{Данные & API}}',
			['R&D', 'Sales & Marketing', 'Отдел & Маркетинг', 'Анализ & отчёт', 'Данные & API'],
			4
		],
		['class inheritance', 'classDiagram\nVehicle <|-- Truck', ['Vehicle', 'Truck'], 1],
		[
			'entity relationship',
			'erDiagram\nCUSTOMER ||--o{ ORDER : places',
			['CUSTOMER', 'ORDER', 'places'],
			1
		]
	] as const) {
		test('diagram artifact renders Mermaid SVG with ' + name, async ({ page }) => {
			const errors = browserErrors(page);
			await setupArtifactThread(page, 'diagram', source);
			await navigateToThread(page, 't-render');
			await page.locator('.artifact-ref-card').click();
			await verifyDiagram(page.locator('.diagram-svg-wrapper img'), [...labels], edges);
			await expect(page.locator('.error-container')).toHaveCount(0);
			expect(errors).toEqual([]);
		});
	}
});

test('opening a historical document citation reloads access and clears a revoked excerpt', async ({
	page
}) => {
	const path = `/api/corpora/citations/example.${'a'.repeat(43)}`;
	await setupMathThread(page, `The answer includes a [Document source](${path}).`);

	let accessible = true;
	await page.route(`**${path}`, (route) =>
		accessible
			? route.fulfill({
					json: { fileName: 'guide'.repeat(35) + '.txt', text: 'The authorized excerpt' }
				})
			: route.fulfill({ status: 404 })
	);
	await navigateToThread(page, 't-render');
	const citation = page.getByRole('link', { name: 'Document source' });
	await citation.click();
	await expect(page.getByText('The authorized excerpt')).toBeVisible();

	for (const width of [1366, 390]) {
		await page.setViewportSize({ width, height: 844 });
		if (width === 390) {
			await expect(
				page.getByRole('navigation').getByRole('button', { name: 'Chat', exact: true })
			).toBeVisible();
		}
		const source = page.locator('.document-source');
		const name = await source.locator('strong').boundingBox();
		const close = await source.getByRole('button', { name: 'Close source' }).boundingBox();
		expect(name!.y).toBeGreaterThan(close!.y + close!.height);
		expect(name!.x + name!.width).toBeLessThanOrEqual(width);
		expect(await source.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
	}
	accessible = false;
	await citation.click();
	await expect(page.getByText('Source unavailable')).toBeVisible();
	await expect(page.getByText('The authorized excerpt')).toHaveCount(0);
});

test.describe('Canvas previews', () => {
	for (const [type, content, selector] of [
		[
			'chart',
			JSON.stringify({
				kind: 'bar',
				labels: ['Jan', 'Feb'],
				series: [{ name: 'Visits', values: [3, 7] }]
			}),
			'canvas'
		],
		[
			'vector_graphic',
			'<svg viewBox="0 0 100 50"><circle cx="25" cy="25" r="20"/></svg>',
			'.vector-svg-wrapper svg'
		],
		['document', '<h1>Orbital flight</h1>', 'iframe'],
		['diagram', 'flowchart LR\nA[Start] --> B[End]', '.diagram-svg-wrapper img']
	]) {
		test('renders ' + type, async ({ page }) => {
			const errors = browserErrors(page);
			await setupArtifactThread(page, type, content);
			await navigateToThread(page, 't-render');
			await page.locator('.artifact-ref-card').click();
			const preview = page.locator('.canvas-content').locator(selector).first();
			await expect(preview).toBeVisible({ timeout: 15000 });
			if (type === 'document') {
				await expect(preview).toHaveAttribute('sandbox', 'allow-scripts');
				await expect(preview.contentFrame().locator('h1')).toHaveText('Orbital flight');
				await page.getByLabel('Preview width').selectOption({ label: 'Mobile · 390' });
				await expect(preview).toHaveCSS('width', '390px');
				await page.getByLabel('Preview width').selectOption({ label: 'Tablet · 768' });
				await expect(preview).toHaveCSS('width', '768px');
			}
			if (type === 'diagram') {
				await verifyDiagram(preview, ['Start', 'End'], 1);
				await expect(page.locator('.error-container')).toHaveCount(0);
				expect(errors).toEqual([]);
			}
			if (type === 'diagram' || type === 'vector_graphic') {
				const downloaded = page.waitForEvent('download');
				await page.getByRole('button', { name: 'Download PNG' }).click();
				const file = await downloaded;
				expect(file.suggestedFilename()).toMatch(/\.png$/);
				expect(await file.failure()).toBeNull();
				const png = await readFile(await file.path());
				expect([...png.subarray(0, 8)]).toEqual([137, 80, 78, 71, 13, 10, 26, 10]);
				const painted = await page.evaluate(
					async (bytes) => {
						const bitmap = await createImageBitmap(new Blob([new Uint8Array(bytes)]));
						const ctx = new OffscreenCanvas(bitmap.width, bitmap.height).getContext('2d')!;
						ctx.drawImage(bitmap, 0, 0);
						bitmap.close();
						const pixels = ctx.getImageData(0, 0, ctx.canvas.width, ctx.canvas.height).data;
						return pixels.some((channel, i) => channel !== pixels[i % 4]);
					},
					[...png]
				);
				expect(painted).toBe(true);
				expect(errors).toEqual([]);
			}
			if (type === 'chart') {
				await expect
					.poll(() =>
						preview.evaluate((node: HTMLCanvasElement) => {
							const ctx = node.getContext('2d');
							return ctx
								?.getImageData(0, 0, node.width, node.height)
								.data.some((value) => value !== 0);
						})
					)
					.toBe(true);
			}
		});
	}
	test('keeps malformed Mermaid source available without leaking error graphics', async ({
		page
	}) => {
		await setupArtifactThread(page, 'diagram', 'invalid graph text');
		await navigateToThread(page, 't-render');
		await page.locator('.artifact-ref-card').click();
		await expect(page.locator('.canvas-content')).toContainText('Diagram render failed', {
			timeout: 15000
		});
		await expect(page.locator('.canvas-content')).not.toContainText('invalid graph text');
		await page.getByRole('button', { name: 'View source', exact: true }).click();
		await expect(page.locator('.canvas-content')).toContainText('invalid graph text');
		await expect(page.locator('body > div[id^="dmermaid"]')).toHaveCount(0);
	});
});

test('a failed diagram preview can be repaired or inspected at an earlier version', async ({
	page
}) => {
	await setupArtifactThread(page, 'diagram', 'invalid graph text', undefined, 'Diagram update', 2);
	const versions = [2, 1].map((version) => ({
		id: 'v' + version,
		artifactId: 'art-diagram-1',
		version,
		title: 'Flow',
		createdAt: new Date().toISOString(),
		createdBy: 'Ops'
	}));
	await page.route('**/api/artifacts/art-diagram-1/versions', (route) =>
		route.fulfill({ json: versions })
	);
	await page.route('**/api/artifacts/art-diagram-1/versions/1', (route) =>
		route.fulfill({ json: { content: 'flowchart LR\nA --> B' } })
	);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	await page.getByRole('button', { name: 'Ask to fix diagram' }).click();
	await expect(page.getByLabel('Message input')).toHaveValue(/fix the selected Mermaid diagram/);
	await page.getByRole('button', { name: 'Browse earlier versions' }).click();
	await page.locator('.version-item').filter({ hasText: 'v1' }).click();
	await expect(page.locator('.diagram-svg-wrapper img')).toBeVisible();
	await expect(page.getByRole('button', { name: 'Ask to fix diagram' })).toHaveCount(0);
});

test('a rejected save keeps the code draft editable', async ({ page }) => {
	await setupArtifactThread(page, 'code', 'const a = 1;');
	await page.route('**/api/artifacts/art-diagram-1/versions', (route) =>
		route.fulfill({ status: 404 })
	);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	await page.getByRole('button', { name: 'Edit code' }).click();
	const editor = page.locator('.cm-content');
	await editor.click();
	await page.keyboard.press('Control+End');
	await page.keyboard.insertText(' // draft');
	await page.getByRole('button', { name: 'Save changes' }).click();
	await expect(page.locator('.canvas-panel [role=alert]')).toContainText('Could not save');
	await expect(editor).toContainText('draft');
});

test('narrow Canvas wraps tabs and actions without horizontal scrolling', async ({ page }) => {
	const titles = [
		'Flow',
		'Sequence',
		'Python',
		'Bars',
		'Table',
		'Vector',
		'Picture',
		'Widget',
		'Web',
		'Report',
		'Notes',
		'Draft',
		'Chart',
		'Sheet',
		'Addition',
		'Flight',
		'Orbit Web'
	];
	await setupArtifactThread(page, 'code', 'print(42)', titles);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').first().click();
	const panel = page.locator('.canvas-panel');
	await panel.evaluate((el) => (el.style.width = '320px'));
	const tabs = panel.getByRole('tab');
	await expect(tabs).toHaveCount(titles.length);
	for (const group of [
		panel.getByRole('tablist'),
		panel.getByRole('toolbar', { name: 'Artifact actions' })
	]) {
		expect(await group.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
	}
	expect(
		await tabs.evaluateAll((items) => new Set(items.map((el) => el.offsetTop)).size)
	).toBeGreaterThan(1);
	await expect(tabs.last()).toBeInViewport();
	await tabs.first().press('End');
	await expect(tabs.last()).toBeFocused();
	await expect(tabs.last()).toHaveAttribute('aria-selected', 'true');
});

test('historical empty versions show a clear state without a load failure', async ({ page }) => {
	await setupArtifactThread(page, 'code', '');
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	await expect(page.getByText('This version has no content.')).toBeVisible();
});

test('an artifact-only assistant reply supports regeneration without empty text actions', async ({
	page
}) => {
	await setupArtifactThread(page, 'code', 'return 42;', undefined, '');
	await navigateToThread(page, 't-render');
	const reply = page.locator('.chat-message').filter({ has: page.locator('.artifact-ref-card') });
	await reply.hover();
	await expect(reply.getByRole('button', { name: 'Regenerate response' })).toBeVisible();
	for (const name of ['Copy message', 'Edit response', 'Share response']) {
		await expect(reply.getByRole('button', { name })).toHaveCount(0);
	}
});

test('a sibling reply opens its own artifact version after reload', async ({ page }) => {
	await setupArtifactThread(page, 'code', 'const latest = 2;', undefined, '');
	await page.route('**/api/threads/t-render/artifacts', (route) =>
		route.fulfill({
			json: [
				{
					id: 'new',
					artifactId: 'art-diagram-1',
					threadId: 't-render',
					messageId: 'newer',
					version: 2,
					type: 'code',
					title: 'Latest',
					language: null,
					createdAt: new Date().toISOString(),
					earlierMessages: [
						{
							messageId: 'm-asst-diagram',
							artifactId: 'art-diagram-1',
							version: 1,
							type: 'code',
							title: 'Original',
							language: null
						}
					]
				}
			]
		})
	);
	await page.route('**/api/artifacts/art-diagram-1/versions/1', (route) =>
		route.fulfill({ json: { content: 'const original = 1;' } })
	);
	await navigateToThread(page, 't-render');
	await page.reload();
	const card = page.locator('.artifact-ref-card');
	await expect(card).toContainText('Original');
	await card.click();
	await expect(page.locator('.version-viewing-badge')).toHaveText('v1');
	await expect(page.locator('.canvas-content')).toContainText('original');
	await expect(page.locator('.canvas-content')).not.toContainText('latest');
});

test('narrow Canvas opens a readable wrapped diff and allows explicit column comparison', async ({
	page
}) => {
	await page.setViewportSize({ width: 390, height: 844 });
	const source = 'const target = "' + 'worker-'.repeat(50);
	await setupArtifactThread(page, 'code', source + 'new";', undefined, 'Capacity update', 2);
	const versions = [2, 1].map((version) => ({
		id: 'v' + version,
		artifactId: 'art-diagram-1',
		version,
		title: 'Capacity',
		createdAt: new Date().toISOString(),
		createdBy: 'Ops'
	}));
	await page.route('**/api/artifacts/art-diagram-1/versions', (route) =>
		route.fulfill({ json: versions })
	);
	await page.route(/art-diagram-1\/versions\/[12]$/, (route) =>
		route.fulfill({
			json: { content: source + (route.request().url().endsWith('1') ? 'old";' : 'new";') }
		})
	);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	await page.getByRole('button', { name: 'Open version history' }).click();
	await page.locator('.version-item').filter({ hasText: 'v1' }).click();
	await page.getByRole('button', { name: 'Compare with current' }).click();
	const diff = page.locator('.inline-diff');
	await expect(diff).toContainText('old";');
	await expect(diff).toContainText('new";');
	expect(await diff.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
	await page.getByRole('button', { name: 'Side-by-side view' }).click();
	await expect(page.locator('.side-panel')).toHaveCount(2);
});

for (const [size, scale] of [
	['SMALL', 0.875],
	['MEDIUM', 1],
	['LARGE', 1.125]
] as const) {
	test(`renders both chat roles at the saved ${size} size relative to the root`, async ({
		page
	}) => {
		await setupMathThread(page, 'A plain response');
		await page.route('**/api/preferences', (route) =>
			route.fulfill({ json: { messageFontSize: size } })
		);
		await navigateToThread(page, 't-render');
		const root = await page
			.locator('html')
			.evaluate((el) => parseFloat(getComputedStyle(el).fontSize));
		for (const role of ['user', 'assistant']) {
			await expect(page.locator(`.chat-message.${role} .message-content`)).toHaveCSS(
				'font-size',
				`${root * scale}px`
			);
		}
	});
}

for (const theme of ['light', 'dark'] as const) {
	test(`inline chart hover preserves color and reports the selected value in ${theme} mode`, async ({
		page
	}) => {
		await page.emulateMedia({ colorScheme: theme });
		const kinds = ['bar', 'doughnut', 'line'];
		await setupMathThread(
			page,
			kinds
				.map((kind) =>
					[
						'```chart',
						JSON.stringify({
							kind,
							labels: ['A', 'B', 'C'],
							series: [{ name: 'Visits', values: kind === 'line' ? [0, 8, 12] : [8, 6, 4] }]
						}),
						'```'
					].join('\n')
				)
				.join('\n\n')
		);
		await navigateToThread(page, 't-render');
		await expect(page.locator('html')).toHaveClass(new RegExp(theme));
		for (const kind of kinds) {
			const canvas = page.locator('.inline-visual canvas').nth(kinds.indexOf(kind));
			await canvas.scrollIntoViewIfNeeded();
			await expect(canvas.locator('..')).toHaveAttribute('aria-busy', 'false');
			const point = await canvas.evaluate((el: HTMLCanvasElement) => {
				const { width: w, height: h } = el;
				const data = el.getContext('2d')!.getImageData(0, 0, w, h).data;
				// Pick an interior pixel of the first series, excluding the legend.
				const blue = (i: number) => data[i + 3] > 120 && data[i + 2] - data[i] > 100;
				for (let y = Math.floor(h * 0.2); y < h - 3; y++)
					for (let x = 3; x < w - 3; x++) {
						const i = (y * w + x) * 4;
						if ([0, -2, 2, -2 * w, 2 * w].every((d) => blue(i + d * 4))) return { x, y, w, h };
					}
				throw new Error('No blue data point');
			});
			const { x, y, w, h } = point;
			const rect = (await canvas.boundingBox())!;
			const sample = () =>
				canvas.evaluate(
					(el: HTMLCanvasElement, [x, y]) =>
						Array.from(el.getContext('2d')!.getImageData(x, y, 1, 1).data),
					[x, y]
				);
			const before = await sample();
			// Tooltips are drawn on the canvas, outside the accessibility tree.
			await canvas.evaluate((el: HTMLCanvasElement) => {
				const ctx = el.getContext('2d')!;
				const draw = ctx.fillText.bind(ctx);
				ctx.fillText = (...args) => {
					if (args[0].startsWith('Visits:')) el.dataset.tooltip = args[0];
					draw(...args);
				};
			});
			await canvas.hover({ position: { x: (x * rect.width) / w, y: (y * rect.height) / h } });
			await expect(canvas).toHaveAttribute('data-tooltip', 'Visits: 8');
			const after = await sample();
			if (kind !== 'line') expect(after[3]).toBeGreaterThan(before[3]);
			expect(after[2] - after[0], kind).toBeGreaterThan(100);
			await page.mouse.move(1, 1);
		}
	});
}

test('saving a sorted spreadsheet preserves the original row order and scalar types', async ({
	page
}) => {
	const header = ['ID', 'Price', 'Active', 'Note', 'Empty'];
	const original = [header, ['007', 9, true, null, ''], ['000', 0, false, null, '']];
	await setupArtifactThread(page, 'spreadsheet', JSON.stringify(original));
	let saved: { content: string; baseVersion: number } | undefined;
	await page.route('**/api/artifacts/art-diagram-1/versions', async (route) => {
		if (route.request().method() !== 'POST') return route.fulfill({ json: [] });
		saved = route.request().postDataJSON();
		await route.fulfill({ json: { version: 2, artifactId: 'art-diagram-1' } });
	});
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	await page.getByRole('button', { name: 'Sort by Price' }).click();
	const cell = page.locator('td.data-cell.numeric').filter({ hasText: /^0$/ });
	await cell.dblclick();
	const input = page.locator('.cell-editor');
	await input.fill('-2.75');
	await input.press('Enter');
	await page.getByRole('button', { name: 'Save changes' }).click();
	await expect.poll(() => saved?.baseVersion).toBe(1);
	expect(JSON.parse(saved!.content)).toEqual([
		header,
		original[1],
		['000', -2.75, false, null, '']
	]);
	await expect(page.locator('td.data-cell').filter({ hasText: '-2.75' })).toBeVisible();
});

test('a page with Markdown keeps its source and exports the original text', async ({ page }) => {
	const source = '# Plan\n\n1. **Review**';
	await setupArtifactThread(page, 'document', source);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	const canvas = page.locator('.canvas-content');
	await expect(canvas.locator('h1')).toHaveText('Plan');
	await expect(canvas.locator('strong')).toHaveText('Review');
	await canvas.getByLabel('View source').click();
	await expect(canvas.locator('pre code')).toHaveText(source);
	const download = page.waitForEvent('download');
	await canvas.getByLabel('Download as markdown').click();
	const file = await download;
	expect(file.suggestedFilename()).toMatch(/\.md$/);
	expect(await readFile(await file.path(), 'utf8')).toBe(source);
});

test('static pages cannot run application scripts', async ({ page }) => {
	await setupArtifactThread(
		page,
		'document',
		'<main>Static</main><script>document.querySelector("main").textContent="Executed"</script><footer>End</footer>'
	);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	const preview = page.frameLocator('.canvas-content iframe');
	await expect(preview.locator('footer')).toHaveText('End');
	await expect(preview.locator('main')).toHaveText('Static');
});

test('mixed page source stays inert even with an embedded script', async ({ page }) => {
	const source = '# Title\n<script>document.body.replaceChildren()</script>';
	await setupArtifactThread(page, 'document', source);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	const canvas = page.locator('.canvas-content');
	await expect(canvas.getByText('Preview unavailable for this format.')).toBeVisible();
	await expect(canvas.locator('pre code,iframe,script')).toHaveCount(0);
	await canvas.getByRole('button', { name: 'View source' }).click();
	await expect(canvas.locator('pre code')).toHaveText(source);
	await expect(canvas.locator('iframe,script')).toHaveCount(0);
});

test('a multi-file application opens the validated HTML entry in the sandbox', async ({ page }) => {
	await setupArtifactThread(page, 'interactive_component', '');
	await page.route('**/api/artifacts/art-diagram-1', (route) =>
		route.fulfill({
			json: {
				version: 1,
				content: '',
				files: [
					{
						path: 'index.html',
						content: '<main>Station</main><script src="station.js"></script>',
						contentType: 'text/html'
					},
					{
						path: 'station.js',
						content: 'document.querySelector("main").textContent="Station ready"',
						contentType: 'text/javascript'
					}
				]
			}
		})
	);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	const canvas = page.locator('.canvas-content');
	await expect(canvas.frameLocator('iframe').getByText('Station ready')).toBeVisible();
	await expect(canvas.locator('.generation')).toHaveCount(0);
	await expect(canvas.locator('iframe')).toHaveAttribute('sandbox', 'allow-scripts');
});

test('a mixed document project cannot enable an active preview through its file tabs', async ({
	page
}) => {
	await setupArtifactThread(page, 'document', '');
	await page.route('**/api/artifacts/art-diagram-1', (route) =>
		route.fulfill({
			json: {
				version: 1,
				content: '',
				files: [
					{
						path: 'index.html',
						content: '# Notes\n<script>alert(1)</script>',
						contentType: 'text/html'
					}
				]
			}
		})
	);
	await navigateToThread(page, 't-render');
	await page.locator('.artifact-ref-card').click();
	const canvas = page.locator('.canvas-content');
	await canvas.getByRole('button', { name: 'View source' }).click();
	await expect(canvas.getByText('index.html').first()).toBeVisible();
	await expect(canvas.getByRole('button', { name: 'Preview', exact: true })).toHaveCount(0);
	await expect(canvas.locator('iframe')).toHaveCount(0);
});
