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
	import ConversationActivity from './ConversationActivity.svelte';
	import type { ConversationActivity as Activity } from '#lib/chat/store.svelte.ts';
	import type { ThreadSummary } from '#lib/chat/types.ts';
	import { formatRelativeShort } from '#lib/chat/dateGroups.ts';
	import { hapticPulse } from '#lib/utils/haptic.ts';

	let {
		thread,
		activity = null,
		active = false,
		menuOpen = false,
		editing = false,
		onclick,
		oncontextmenu,
		onrename,
		oncanceledit
	}: {
		thread: ThreadSummary;
		activity?: Activity;
		active?: boolean;
		menuOpen?: boolean;
		editing?: boolean;
		onclick: () => void;
		oncontextmenu?: (position: { x: number; y: number }) => void;
		onrename?: (title: string) => void;
		oncanceledit?: () => void;
	} = $props();

	let editInput: HTMLInputElement | undefined = $state(undefined);
	let editValue = $state('');
	let editSubmitted = false;

	const displayTitle = $derived(thread.title || 'New conversation');
	const relativeTime = $derived(formatRelativeShort(thread.updatedAt));

	$effect(() => {
		if (editing) {
			editValue = thread.title ?? '';
			editSubmitted = false;
			requestAnimationFrame(() => {
				editInput?.focus();
				editInput?.select();
			});
		}
	});

	function handleContextMenu(e: MouseEvent) {
		e.preventDefault();
		hapticPulse();
		oncontextmenu?.({ x: e.clientX, y: e.clientY });
	}

	function handleKebabClick(e: MouseEvent) {
		e.stopPropagation();
		const target = e.currentTarget as HTMLElement;
		const rect = target.getBoundingClientRect();
		oncontextmenu?.({ x: rect.right, y: rect.bottom });
	}

	function handleEditKeydown(e: KeyboardEvent) {
		if (e.key === 'Enter') {
			e.preventDefault();
			editSubmitted = true;
			const trimmed = editValue.trim();
			if (trimmed && onrename) {
				onrename(trimmed);
			} else {
				oncanceledit?.();
			}
		} else if (e.key === 'Escape') {
			e.preventDefault();
			editSubmitted = true;
			oncanceledit?.();
		}
	}

	function handleEditBlur() {
		if (editSubmitted) return;
		const trimmed = editValue.trim();
		if (trimmed && onrename) {
			onrename(trimmed);
		} else {
			oncanceledit?.();
		}
	}
</script>

{#if editing}
	<div class="conversation-item editing" class:active>
		<input
			bind:this={editInput}
			bind:value={editValue}
			type="text"
			class="edit-input"
			maxlength={500}
			onkeydown={handleEditKeydown}
			onblur={handleEditBlur}
			aria-label="Rename conversation"
		/>
	</div>
{:else}
	<div
		class="conversation-item-wrapper"
		class:active
		class:menuOpen
		role="group"
		aria-label={displayTitle}
		oncontextmenu={handleContextMenu}
	>
		<button
			type="button"
			class="conversation-item"
			class:active
			{onclick}
			aria-current={active ? 'page' : undefined}
		>
			{#if thread.pinned}
				<svg
					class="pin-icon"
					width="12"
					height="12"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M12 17v5" /><path
						d="M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V17h14v-1.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V5a2 2 0 0 0-2-2h-2a2 2 0 0 0-2 2v5.76Z"
					/>
				</svg>
			{/if}
			<span class="conv-title">{displayTitle}</span>
			<span class="activity-slot"><ConversationActivity state={activity} /></span>
			<time
				class="conv-time"
				datetime={thread.updatedAt}
				title={new Date(thread.updatedAt).toLocaleString()}
			>
				{relativeTime}
			</time>
		</button>
		{#if oncontextmenu}
			<button
				type="button"
				class="kebab-button"
				onclick={handleKebabClick}
				aria-haspopup="menu"
				aria-expanded={menuOpen}
				aria-label="Thread actions for {displayTitle}"
			>
				<svg
					width="14"
					height="14"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<circle cx="12" cy="5" r="1" /><circle cx="12" cy="12" r="1" /><circle
						cx="12"
						cy="19"
						r="1"
					/>
				</svg>
			</button>
		{/if}
	</div>
{/if}

<style>
	.conversation-item-wrapper {
		display: flex;
		align-items: center;
		border-radius: var(--radius-md);
		position: relative;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.conversation-item-wrapper.menuOpen .kebab-button,
	.conversation-item-wrapper:hover .kebab-button,
	.conversation-item-wrapper:focus-within .kebab-button {
		opacity: 1;
	}

	.conversation-item {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		flex: 1;
		min-width: 0;
		padding: var(--space-2_5) var(--space-3);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.conversation-item-wrapper:where(:hover, :focus-within, .menuOpen) {
		background: var(--color-state-hover-bg);
	}

	.conversation-item-wrapper.active,
	.conversation-item.editing.active {
		background: var(--color-accent-subtle-bg);
	}
	.conversation-item.active {
		color: var(--color-accent);
	}

	.conversation-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.pin-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.active .pin-icon {
		color: var(--color-accent);
		opacity: 0.7;
	}

	.activity-slot {
		display: grid;
		place-items: center;
		flex: 0 0 14px;
	}
	.conv-title {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.conv-time {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		font-variant-numeric: tabular-nums;
		margin-left: auto;
		padding-left: var(--space-2);
		transition: opacity var(--duration-fast) var(--ease-out);
	}

	.active .conv-time {
		color: var(--color-accent);
		opacity: 0.6;
	}

	.kebab-button {
		flex-shrink: 0;
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-7);
		height: var(--space-7);
		min-width: var(--space-7);
		min-height: var(--space-7);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-md);
		margin-right: var(--space-1_5);
		transition:
			opacity var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out);
	}

	@media (hover: hover) {
		.kebab-button {
			opacity: 0;
		}
	}

	@media (hover: none) {
		.kebab-button {
			opacity: 0.5;
		}
	}

	.kebab-button:hover {
		color: var(--color-text-primary);
		opacity: 1;
	}

	.kebab-button:focus-visible {
		opacity: 1;
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.conversation-item.editing {
		padding: var(--space-1) var(--space-1_5);
	}

	.edit-input {
		width: 100%;
		padding: var(--space-1_5) var(--space-2);
		border: 1px solid var(--color-border-focus);
		border-radius: var(--radius-sm);
		background: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.edit-input:focus {
		outline: none;
	}

	@media (prefers-reduced-motion: reduce) {
		.conversation-item-wrapper,
		.conversation-item,
		.kebab-button,
		.conv-time {
			transition: none;
		}
	}
</style>
