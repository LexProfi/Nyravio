<!--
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
 -->
<script lang="ts">
	import { onMount } from 'svelte';
	import { EditorView } from '@codemirror/view';
	import {
		createCompartments,
		createEditorState,
		createNyravioTheme,
		getLanguageExtension,
		type EditorCompartments
	} from '#lib/artifact/editor-service.ts';

	let {
		code,
		language,
		dark = false,
		wordWrap = false,
		onchange
	}: {
		code: string;
		language: string | null;
		dark?: boolean;
		wordWrap?: boolean;
		onchange?: (content: string) => void;
	} = $props();

	let containerEl: HTMLDivElement | undefined = $state();
	let view: EditorView | null = $state(null);
	let compartments: EditorCompartments | null = $state(null);
	let loading = $state(true);

	onMount(() => {
		let destroyed = false;
		const cmpts = createCompartments();
		compartments = cmpts;

		createEditorState(code, language, cmpts, { dark, wordWrap, onchange }).then((state) => {
			if (destroyed || !containerEl) return;
			view = new EditorView({ state, parent: containerEl });
			loading = false;
		});

		return () => {
			destroyed = true;
			if (view) {
				view.destroy();
				view = null;
			}
		};
	});

	// Reconfigure theme when dark mode changes
	$effect(() => {
		const isDark = dark;
		const v = view;
		const c = compartments;
		if (!v || !c) return;
		v.dispatch({ effects: c.theme.reconfigure(createNyravioTheme(isDark)) });
	});

	// Reconfigure word wrap
	$effect(() => {
		const wrap = wordWrap;
		const v = view;
		const c = compartments;
		if (!v || !c) return;
		v.dispatch({ effects: c.wordWrap.reconfigure(wrap ? EditorView.lineWrapping : []) });
	});

	// Reconfigure language
	$effect(() => {
		const lang = language;
		const v = view;
		const c = compartments;
		if (!v || !c) return;
		let cancelled = false;
		getLanguageExtension(lang).then((ext) => {
			if (cancelled) return;
			v.dispatch({ effects: c.language.reconfigure(ext ?? []) });
		});
		return () => {
			cancelled = true;
		};
	});

	function handleKeyDown(e: KeyboardEvent) {
		// Prevent canvas shortcuts from firing inside the editor
		e.stopPropagation();
	}
</script>

<!-- svelte-ignore a11y_no_static_element_interactions -->
<div class="code-editor" onkeydown={handleKeyDown}>
	{#if loading}
		<div class="editor-loading" aria-label="Loading editor" aria-busy="true">
			<div class="shimmer" style="width: 80%"></div>
			<div class="shimmer" style="width: 60%"></div>
			<div class="shimmer" style="width: 70%"></div>
			<div class="shimmer" style="width: 50%"></div>
		</div>
	{/if}
	<div class="editor-container" class:hidden={loading} bind:this={containerEl}></div>
</div>

<style>
	.code-editor {
		display: flex;
		flex-direction: column;
		flex: 1;
		min-height: 0;
		overflow: hidden;
	}

	.editor-container {
		flex: 1;
		min-height: 0;
		overflow: hidden;
	}

	.editor-container :global(.cm-editor) {
		height: 100%;
		outline: none;
	}

	.editor-container :global(.cm-scroller) {
		overflow: auto;
	}

	.editor-container.hidden {
		display: none;
	}

	.editor-loading {
		display: flex;
		flex-direction: column;
		padding: var(--space-4);
		gap: var(--space-3);
		flex: 1;
	}

	.shimmer {
		height: var(--space-4);
		background: linear-gradient(
			90deg,
			var(--color-surface-sunken) 25%,
			var(--color-surface-elevated) 50%,
			var(--color-surface-sunken) 75%
		);
		background-size: 200% 100%;
		animation: shimmer 1.5s ease-in-out infinite;
		border-radius: var(--radius-sm);
	}

	@keyframes shimmer {
		0% {
			background-position: 200% 0;
		}
		100% {
			background-position: -200% 0;
		}
	}
</style>
