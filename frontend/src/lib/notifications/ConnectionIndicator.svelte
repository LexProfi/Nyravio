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
	import { eventStore } from '#lib/events/store.svelte.ts';

	const STATE_META: Record<
		string,
		{ label: string; className: string }
	> = {
		connected: { label: 'Connected', className: 'connected' },
		connecting: { label: 'Connecting', className: 'connecting' },
		reconnecting: { label: 'Reconnecting', className: 'reconnecting' },
		disconnected: { label: 'Disconnected', className: 'disconnected' }
	};

	const meta = $derived(STATE_META[eventStore.connectionState] ?? STATE_META.disconnected);
</script>

<span
	class="connection-indicator {meta.className}"
	role="status"
	aria-label={meta.label}
	title={meta.label}
>
	<span class="indicator-dot" aria-hidden="true"></span>
</span>

<style>
	.connection-indicator {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		flex-shrink: 0;
	}

	.indicator-dot {
		width: 8px;
		height: 8px;
		border-radius: var(--radius-full);
		transition:
			background-color var(--duration-fast) var(--ease-out),
			opacity var(--duration-fast) var(--ease-out);
	}

	.connected .indicator-dot {
		background-color: var(--color-feedback-success-icon);
		opacity: 0.6;
	}

	.connected:hover .indicator-dot {
		opacity: 1;
	}

	.connecting .indicator-dot,
	.reconnecting .indicator-dot {
		background-color: var(--color-feedback-warning-icon);
		animation: pulse 1.5s ease-in-out infinite;
	}

	.disconnected .indicator-dot {
		background-color: var(--color-feedback-error-icon);
	}

	@keyframes pulse {
		0%,
		100% {
			opacity: 1;
		}
		50% {
			opacity: 0.3;
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.indicator-dot {
			transition: none;
			animation: none;
		}

		.connecting .indicator-dot,
		.reconnecting .indicator-dot {
			opacity: 0.7;
		}
	}
</style>
