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

import { Editor } from '@tiptap/core';
import StarterKit from '@tiptap/starter-kit';
import Link from '@tiptap/extension-link';
import Image from '@tiptap/extension-image';
import Placeholder from '@tiptap/extension-placeholder';
import Underline from '@tiptap/extension-underline';
import { Markdown } from 'tiptap-markdown';
import type { TiptapEditorOptions } from './tiptap-service.ts';

export function createEditor(options: TiptapEditorOptions): Editor {
	const editor = new Editor({
		element: options.element,
		editable: options.editable ?? false,
		content: options.content,
		extensions: [
			StarterKit.configure({
				link: false,
				underline: false,
				heading: { levels: [1, 2, 3, 4, 5, 6] },
				codeBlock: { HTMLAttributes: { class: 'rich-doc-code-block' } }
			}),
			Link.configure({
				openOnClick: false,
				autolink: true,
				linkOnPaste: true,
				HTMLAttributes: { rel: 'noopener noreferrer nofollow' }
			}),
			Image.configure({
				inline: true,
				allowBase64: true
			}),
			Underline,
			Placeholder.configure({
				placeholder: 'Start writing...'
			}),
			Markdown.configure({
				html: false,
				transformPastedText: true,
				transformCopiedText: true
			})
		],
		onUpdate: ({ editor: e }) => {
			if (options.onUpdate) {
				const storage = e.storage as unknown as Record<string, Record<string, unknown>>;
				const md = (storage.markdown?.getMarkdown as (() => string) | undefined)?.() ?? e.getHTML();
				options.onUpdate(md);
			}
		},
		onFocus: () => {
			options.onFocus?.();
		},
		onBlur: () => {
			options.onBlur?.();
		}
	});

	return editor;
}
