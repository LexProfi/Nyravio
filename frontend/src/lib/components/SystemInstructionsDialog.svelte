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
	import { fade, fly } from 'svelte/transition';
	import { toast } from 'svelte-sonner';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import type { ThreadSummary } from '#lib/chat/types.ts';
	import Button from './Button.svelte';

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);
	const MAX_CHARS = 32768;

	let {
		thread,
		open,
		onclose
	}: {
		thread: ThreadSummary | null;
		open: boolean;
		onclose: () => void;
	} = $props();

	let dialogRef: HTMLDivElement | undefined = $state(undefined);
	let textareaRef: HTMLTextAreaElement | undefined = $state(undefined);
	let value = $state('');
	let saving = $state(false);
	let previouslyFocused: HTMLElement | null = $state(null);

	import { api } from '#lib/api/client.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	type Sources = { mode: string; active: string[]; excluded: string[] };
	let sources = $state<Sources>();
	$effect(() => {
		if (!open || !thread) return;
		sources = undefined;
		let live = true;
		const model = modelStore.resolveEffectiveModelInfo()?.id;
		void api
			.get<Sources>(
				`/api/threads/${encodeURIComponent(thread.id)}/instruction-sources?modelId=${encodeURIComponent(model ?? '')}`
			)
			.then((data) => {
				if (live) sources = data;
			})
			.catch(() => {});
		return () => {
			live = false;
		};
	});
	const charCount = $derived(value.length);
	const isDirty = $derived(value !== (thread?.systemPromptOverride ?? ''));

	$effect(() => {
		if (open && thread) {
			previouslyFocused = document.activeElement as HTMLElement | null;
			value = thread.systemPromptOverride ?? '';
			document.body.style.overflow = 'hidden';
			requestAnimationFrame(() => {
				textareaRef?.focus();
			});
		}
		return () => {
			document.body.style.overflow = '';
		};
	});

	function closeDialog() {
		onclose();
		previouslyFocused?.focus();
	}

	$effect(() => {
		if (!open) return;
		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				if (isDirty && !saving) {
					const leave = confirm('You have unsaved changes. Discard them?');
					if (!leave) return;
				}
				closeDialog();
				return;
			}
			if ((e.metaKey || e.ctrlKey) && e.key === 'Enter') {
				e.preventDefault();
				handleSave();
				return;
			}
			if (e.key === 'Tab' && dialogRef) {
				const focusable = dialogRef.querySelectorAll<HTMLElement>(
					'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
				);
				if (focusable.length === 0) return;
				const first = focusable[0];
				const last = focusable[focusable.length - 1];
				if (e.shiftKey && document.activeElement === first) {
					e.preventDefault();
					last.focus();
				} else if (!e.shiftKey && document.activeElement === last) {
					e.preventDefault();
					first.focus();
				}
			}
		}
		document.addEventListener('keydown', handleKeydown);
		return () => document.removeEventListener('keydown', handleKeydown);
	});

	async function handleSave() {
		if (!thread || saving) return;
		saving = true;
		try {
			const prompt = value.trim() || null;
			await chatStore.updateThreadSystemPrompt(thread.id, prompt);
			toast.success(prompt ? 'System instructions saved' : 'System instructions cleared');
			closeDialog();
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save system instructions');
		} finally {
			saving = false;
		}
	}

	function handleClear() {
		value = '';
	}

	function handleBackdropClick() {
		if (isDirty && !saving) {
			const leave = confirm('You have unsaved changes. Discard them?');
			if (!leave) return;
		}
		closeDialog();
	}
</script>

{#if open}
	<div
		class="si-backdrop"
		onclick={handleBackdropClick}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="si-dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="si-dialog-title"
		aria-describedby="si-dialog-desc"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="si-dialog-title" class="si-title">System instructions</h2>
		<p id="si-dialog-desc" class="si-desc">
			Applies to this conversation only.
			{#if sources}<br />{sources.mode} · Active — {sources.active.join(', ')}
				{#if sources.excluded.length}<br />Replaced — {sources.excluded.join(', ')}{/if}{/if}
		</p>

		<div class="si-textarea-group">
			<textarea
				bind:this={textareaRef}
				class="si-textarea"
				bind:value
				maxlength={MAX_CHARS}
				rows={8}
				placeholder="Enter custom system instructions for this conversation..."
				aria-label="System instructions"></textarea>
			<div class="si-meta">
				<span class="si-char-count" class:near-limit={charCount > MAX_CHARS * 0.9}>
					{charCount.toLocaleString()} / {MAX_CHARS.toLocaleString()}
				</span>
			</div>
		</div>

		<div class="si-actions">
			<Button variant="ghost" size="sm" onclick={handleClear} disabled={saving || !value}>
				Clear
			</Button>
			<div class="si-actions-right">
				<Button variant="secondary" size="sm" onclick={handleBackdropClick} disabled={saving}
					>Cancel</Button
				>
				<Button
					variant="primary"
					size="sm"
					onclick={handleSave}
					disabled={!isDirty || saving}
					loading={saving}
				>
					Save
				</Button>
			</div>
		</div>
	</div>
{/if}

<style>
	.si-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.si-dialog {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 520px;
		max-height: calc(100vh - var(--space-8));
		overflow-y: auto;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-5);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.si-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.si-desc {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0;
		line-height: 1.4;
	}

	.si-textarea-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.si-textarea {
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		line-height: 1.5;
		resize: vertical;
		min-height: 8rem;
	}

	.si-textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.si-textarea::placeholder {
		color: var(--color-text-disabled);
	}

	.si-meta {
		display: flex;
		justify-content: flex-end;
	}

	.si-char-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
	}

	.si-char-count.near-limit {
		color: var(--color-feedback-warning-fg);
	}

	.si-actions {
		display: flex;
		justify-content: space-between;
		align-items: center;
		margin-top: var(--space-1);
	}

	.si-actions-right {
		display: flex;
		gap: var(--space-2);
	}

	@media (prefers-reduced-motion: reduce) {
		.si-backdrop,
		.si-dialog {
			transition: none;
		}
	}
</style>
