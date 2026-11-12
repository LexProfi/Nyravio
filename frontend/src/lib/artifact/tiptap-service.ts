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

import type { Editor } from '@tiptap/core';

export interface TiptapHeading {
	level: number;
	text: string;
	pos: number;
}

export interface TiptapEditorOptions {
	element: HTMLElement;
	content: string;
	dark?: boolean;
	editable?: boolean;
	onUpdate?: (markdown: string) => void;
	onFocus?: () => void;
	onBlur?: () => void;
}

let _modulesPromise: Promise<typeof import('./tiptap-modules.ts')> | null = null;

function loadModules() {
	if (!_modulesPromise) {
		_modulesPromise = import('./tiptap-modules.ts').catch((err) => {
			_modulesPromise = null;
			throw err;
		});
	}
	return _modulesPromise;
}

export async function createTiptapEditor(options: TiptapEditorOptions): Promise<Editor> {
	const { createEditor } = await loadModules();
	return createEditor(options);
}

export function getHeadings(editor: Editor): TiptapHeading[] {
	const headings: TiptapHeading[] = [];
	editor.state.doc.descendants((node, pos) => {
		if (node.type.name === 'heading') {
			headings.push({
				level: node.attrs.level as number,
				text: node.textContent,
				pos
			});
		}
	});
	return headings;
}

export function countWords(text: string): number {
	const trimmed = text.trim();
	if (!trimmed) return 0;
	return trimmed.split(/\s+/).length;
}
