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
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import Button from './Button.svelte';
	import Input from './Input.svelte';

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);

	let {
		open,
		onclose,
		oncreated
	}: {
		open: boolean;
		onclose: () => void;
		oncreated?: (projectId: string) => void;
	} = $props();

	let name = $state('');
	let description = $state('');
	let nameError = $state('');
	let serverError = $state('');
	let dialogRef: HTMLDivElement | undefined = $state(undefined);

	const NAME_MAX = 255;
	const DESCRIPTION_MAX = 5000;

	$effect(() => {
		if (open) {
			name = '';
			description = '';
			nameError = '';
			serverError = '';
			requestAnimationFrame(() => {
				const input = dialogRef?.querySelector<HTMLInputElement>('input');
				input?.focus();
			});
		}
	});

	$effect(() => {
		if (!open) return;
		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				onclose();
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

	function validate(): boolean {
		const trimmed = name.trim();
		if (!trimmed) {
			nameError = 'Project name is required';
			return false;
		}
		if (trimmed.length > NAME_MAX) {
			nameError = `Name must be ${NAME_MAX} characters or fewer`;
			return false;
		}
		nameError = '';
		return true;
	}

	async function handleSubmit() {
		if (!validate()) return;
		serverError = '';
		try {
			const project = await projectStore.createProject({
				name: name.trim(),
				description: description.trim() || undefined
			});
			onclose();
			oncreated?.(project.id);
		} catch (err) {
			serverError = err instanceof Error ? err.message : 'Failed to create project';
		}
	}
</script>

{#if open}
	<div
		class="dialog-backdrop"
		onclick={onclose}
		role="presentation"
		transition:fade={{ duration: transitionDuration }}
	></div>
	<div
		class="dialog"
		role="dialog"
		aria-modal="true"
		aria-labelledby="create-project-title"
		bind:this={dialogRef}
		transition:fly={{ y: 8, duration: transitionDuration }}
	>
		<h2 id="create-project-title" class="dialog-title">New project</h2>

		<form
			class="dialog-form"
			onsubmit={(e) => {
				e.preventDefault();
				handleSubmit();
			}}
		>
			<Input
				label="Name"
				placeholder="My project"
				bind:value={name}
				error={nameError}
				maxlength={NAME_MAX}
				autocomplete="off"
			/>

			<div class="textarea-group">
				<label for="project-description" class="textarea-label">Description</label>
				<textarea
					id="project-description"
					class="textarea-field"
					placeholder="What is this project about?"
					bind:value={description}
					maxlength={DESCRIPTION_MAX}
					rows={3}></textarea>
			</div>

			{#if serverError}
				<p class="server-error" role="alert">{serverError}</p>
			{/if}

			<div class="dialog-actions">
				<Button variant="secondary" size="sm" onclick={onclose}>Cancel</Button>
				<Button
					variant="primary"
					size="sm"
					onclick={handleSubmit}
					disabled={projectStore.isCreating}
				>
					{projectStore.isCreating ? 'Creating...' : 'Create'}
				</Button>
			</div>
		</form>
	</div>
{/if}

<style>
	.dialog-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.dialog {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: calc(100% - var(--space-8));
		max-width: 480px;
		background: var(--color-surface-elevated);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		padding: var(--space-6);
		z-index: calc(var(--z-modal) + 1);
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.dialog-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.dialog-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.textarea-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.textarea-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.textarea-field {
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background-color: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		line-height: var(--leading-relaxed);
		resize: vertical;
		min-height: var(--space-16);
	}

	.textarea-field::placeholder {
		color: var(--color-text-tertiary);
	}

	.textarea-field:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.server-error {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
		margin: 0;
	}

	.dialog-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		margin-top: var(--space-1);
	}

	@media (prefers-reduced-motion: reduce) {
		.dialog-backdrop,
		.dialog {
			transition: none;
		}
	}
</style>
