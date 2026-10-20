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
	import type { Notification } from './types.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import { notificationStore } from './store.svelte.ts';

	interface Props {
		notification: Notification;
		onnavigate?: (href: string) => void;
	}

	let { notification, onnavigate }: Props = $props();

	const timestamp = $derived(
		formatTimestamp(notification.createdAt, displaySettingsStore.timestampFormat)
	);

	function handleClick() {
		if (!notification.read) {
			notificationStore.markRead(notification.id);
		}
		if (notification.actionHref && onnavigate) {
			onnavigate(notification.actionHref);
		}
	}

	function handleDismiss() {
		notificationStore.dismiss(notification.id);
	}
</script>

<div class="notification-item" class:unread={!notification.read} role="listitem">
	<button type="button" class="item-main" onclick={handleClick}>
		<span class="item-icon severity-{notification.severity}" aria-hidden="true">
			{#if notification.severity === 'info'}
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
				>
					<circle cx="12" cy="12" r="10" />
					<line x1="12" y1="16" x2="12" y2="12" />
					<line x1="12" y1="8" x2="12.01" y2="8" />
				</svg>
			{:else if notification.severity === 'success'}
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
				>
					<path d="M22 11.08V12a10 10 0 1 1-5.93-9.14" />
					<polyline points="22 4 12 14.01 9 11.01" />
				</svg>
			{:else if notification.severity === 'warning'}
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
				>
					<path
						d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
					/>
					<line x1="12" y1="9" x2="12" y2="13" />
					<line x1="12" y1="17" x2="12.01" y2="17" />
				</svg>
			{:else}
				<svg
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
				>
					<circle cx="12" cy="12" r="10" />
					<line x1="15" y1="9" x2="9" y2="15" />
					<line x1="9" y1="9" x2="15" y2="15" />
				</svg>
			{/if}
		</span>

		<span class="item-content">
			<span class="item-title">{notification.title}</span>
			{#if notification.description}
				<span class="item-description">{notification.description}</span>
			{/if}
			<span class="item-timestamp">{timestamp}</span>
		</span>
	</button>

	<button
		class="item-dismiss"
		onclick={handleDismiss}
		aria-label="Dismiss notification"
		type="button"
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
		>
			<line x1="18" y1="6" x2="6" y2="18" />
			<line x1="6" y1="6" x2="18" y2="18" />
		</svg>
	</button>
</div>

<style>
	.notification-item {
		display: flex;
		align-items: flex-start;
		gap: 0;
		padding-right: var(--space-1);
		border-radius: var(--radius-md);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.notification-item.unread {
		background-color: var(--color-state-selected-bg);
	}

	.notification-item:hover {
		background-color: var(--color-state-hover-bg);
	}

	.item-main {
		display: flex;
		align-items: flex-start;
		gap: var(--space-2_5);
		flex: 1;
		min-width: 0;
		padding: var(--space-2_5) var(--space-2_5) var(--space-2_5) var(--space-3);
		border: none;
		background: none;
		font-family: var(--font-sans);
		text-align: left;
		cursor: pointer;
		border-radius: var(--radius-md);
	}

	.item-main:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.item-icon {
		display: flex;
		align-items: center;
		justify-content: center;
		flex-shrink: 0;
		width: 20px;
		height: 20px;
		margin-top: 1px;
	}

	.severity-info {
		color: var(--color-feedback-info-icon);
	}

	.severity-success {
		color: var(--color-feedback-success-icon);
	}

	.severity-warning {
		color: var(--color-feedback-warning-icon);
	}

	.severity-error {
		color: var(--color-feedback-error-icon);
	}

	.item-content {
		flex: 1;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.item-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		line-height: var(--line-height-tight);
	}

	.item-description {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--line-height-tight);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.item-timestamp {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		line-height: var(--line-height-tight);
	}

	.item-dismiss {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-7);
		height: var(--space-7);
		margin-top: var(--space-2);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		border-radius: var(--radius-sm);
		cursor: pointer;
		flex-shrink: 0;
		opacity: 0;
		transition:
			opacity var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.notification-item:hover .item-dismiss,
	.notification-item:focus-within .item-dismiss {
		opacity: 1;
	}

	.item-dismiss:hover {
		color: var(--color-text-primary);
		background-color: var(--color-state-hover-bg);
	}

	.item-dismiss:focus-visible {
		opacity: 1;
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.notification-item,
		.item-dismiss {
			transition: none;
		}
	}
</style>
