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
	import { fade } from 'svelte/transition';
	import { errorStore } from './store.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';

	const reducedMotion = $derived(reducedMotionStore.active);
	let modalEl: HTMLElement | undefined = $state(undefined);

	function handleSignIn() {
		const returnUrl = errorStore.returnUrl ?? '/';
		window.location.href = `/login?returnUrl=${encodeURIComponent(returnUrl)}`;
	}

	$effect(() => {
		if (!errorStore.sessionExpired) return;
		function handleKeydown(e: KeyboardEvent) {
			if (e.key === 'Escape') {
				e.preventDefault();
				return;
			}
			if (e.key !== 'Tab' || !modalEl) return;
			const focusable = modalEl.querySelectorAll<HTMLElement>(
				'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
			);
			if (focusable.length === 0) {
				e.preventDefault();
				return;
			}
			const first = focusable[0];
			const last = focusable[focusable.length - 1];
			if (e.shiftKey) {
				if (document.activeElement === first || !modalEl.contains(document.activeElement)) {
					e.preventDefault();
					last.focus();
				}
			} else {
				if (document.activeElement === last || !modalEl.contains(document.activeElement)) {
					e.preventDefault();
					first.focus();
				}
			}
		}
		document.addEventListener('keydown', handleKeydown);
		return () => document.removeEventListener('keydown', handleKeydown);
	});

	function autofocus(node: HTMLElement) {
		modalEl = node;
		node.focus();
	}
</script>

{#if errorStore.sessionExpired}
	<div
		class="session-backdrop"
		role="presentation"
		transition:fade={{ duration: reducedMotion ? 0 : 150 }}
	></div>
	<div
		class="session-modal"
		role="alertdialog"
		aria-modal="true"
		aria-labelledby="session-expired-title"
		aria-describedby="session-expired-message"
		tabindex="-1"
		use:autofocus
		transition:fade={{ duration: reducedMotion ? 0 : 150 }}
	>
		<div class="modal-icon" aria-hidden="true">
			<svg
				width="32"
				height="32"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="1.5"
				stroke-linecap="round"
				stroke-linejoin="round"
				aria-hidden="true"
			>
				<rect x="3" y="11" width="18" height="11" rx="2" ry="2" />
				<path d="M7 11V7a5 5 0 0 1 10 0v4" />
			</svg>
		</div>
		<h2 id="session-expired-title" class="modal-title">Session expired</h2>
		<p id="session-expired-message" class="modal-message">
			Your session has expired — please sign in again.
		</p>
		<button type="button" class="modal-action" onclick={handleSignIn}>Sign in</button>
	</div>
{/if}

<style>
	.session-backdrop {
		position: fixed;
		inset: 0;
		background-color: var(--color-overlay);
		z-index: var(--z-modal);
		backdrop-filter: blur(var(--blur-sm));
	}

	.session-modal {
		position: fixed;
		top: 50%;
		left: 50%;
		transform: translate(-50%, -50%);
		width: min(400px, calc(100vw - var(--space-8)));
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-8) var(--space-6);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-xl);
		box-shadow: var(--shadow-lg);
		z-index: calc(var(--z-modal) + 1);
		text-align: center;
	}

	.modal-icon {
		color: var(--color-text-tertiary);
		margin-bottom: var(--space-1);
	}

	.modal-title {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.modal-message {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		line-height: var(--line-height-normal);
		margin: 0;
	}

	.modal-action {
		margin-top: var(--space-2);
		padding: var(--space-2_5) var(--space-6);
		border: none;
		border-radius: var(--radius-md);
		background-color: var(--color-accent);
		color: var(--color-text-inverse);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			box-shadow var(--duration-fast) var(--ease-out);
	}

	.modal-action:hover {
		background-color: var(--color-accent-hover);
	}

	.modal-action:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.session-backdrop {
			backdrop-filter: none;
		}

		.modal-action {
			transition: none;
		}
	}
</style>
