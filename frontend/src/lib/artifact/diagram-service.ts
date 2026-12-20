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

interface MermaidAPI {
	initialize(config: Record<string, unknown>): void;
	render(id: string, definition: string): Promise<{ svg: string }>;
}

let mermaidPromise: Promise<MermaidAPI> | null = null;
let currentThemeDark = false;

function getMermaid(): Promise<MermaidAPI> {
	if (!mermaidPromise) {
		mermaidPromise = import('mermaid')
			.then((mod) => {
				const mermaid = mod.default;
				mermaid.initialize({
					startOnLoad: false,
					theme: currentThemeDark ? 'dark' : 'default',
					securityLevel: 'strict',
					suppressErrorRendering: true
				});
				return mermaid as unknown as MermaidAPI;
			})
			.catch((err) => {
				mermaidPromise = null;
				throw err;
			});
	}
	return mermaidPromise;
}

let renderCounter = 0;

export interface DiagramRenderResult {
	svg: string | null;
	error: string | null;
}

const RENDER_TIMEOUT_MS = 5000;

export async function renderDiagram(source: string, id?: string): Promise<DiagramRenderResult> {
	const renderId = id ?? `mermaid-${++renderCounter}`;
	try {
		const mermaid = await getMermaid();
		let timeout: ReturnType<typeof setTimeout> | undefined;
		const result = await Promise.race([
			mermaid.render(renderId, source),
			new Promise<never>(
				(_, reject) =>
					(timeout = setTimeout(
						() => reject(new Error('Diagram render timed out')),
						RENDER_TIMEOUT_MS
					))
			)
		]).finally(() => clearTimeout(timeout));
		return { svg: result.svg, error: null };
	} catch (e) {
		return { svg: null, error: e instanceof Error ? e.message : 'Failed to render diagram' };
	}
}

export async function updateMermaidTheme(dark: boolean): Promise<void> {
	currentThemeDark = dark;
	if (!mermaidPromise) return;
	try {
		const mermaid = await mermaidPromise;
		mermaid.initialize({
			startOnLoad: false,
			theme: dark ? 'dark' : 'default',
			securityLevel: 'strict',
			suppressErrorRendering: true
		});
	} catch {
		// mermaid not yet loaded or failed to load — theme will apply on next successful load
	}
}

export function preloadMermaid(): void {
	getMermaid();
}
