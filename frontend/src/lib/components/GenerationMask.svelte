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
	let {
		label,
		silent = false,
		compact = false,
		loading = false
	}: {
		label: string;
		silent?: boolean;
		compact?: boolean;
		loading?: boolean;
	} = $props();
</script>

<div class="generation" class:compact class:loading role="status">
	{#if !loading && !compact}
		<div class="glass" aria-hidden="true">
			<div class="ice"></div>
			<div class="iris"></div>
			<div class="pearl"></div>
		</div>
	{/if}
	<span class:sr-only={silent}>{label}</span>
</div>

<style>
	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		overflow: hidden;
		clip-path: inset(50%);
		white-space: nowrap;
	}
	.generation {
		position: absolute;
		inset: 0;
		display: grid;
		align-items: end;
		justify-items: start;
		overflow: hidden;
		isolation: isolate;
		pointer-events: none;
		background: var(--color-surface);
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		letter-spacing: 0.025em;
	}
	.glass {
		--ice: oklch(57% 0.12 217);
		--iris: oklch(54% 0.16 291);
		--pearl: oklch(58% 0.13 323);
		--blue: var(--color-accent);
		position: absolute;
		inset: 0;
		z-index: -1;
		mask: radial-gradient(circle, black 1px, transparent 1.75px) center / 10px 10px;
		background: color-mix(in oklch, var(--blue) 9%, transparent);
	}
	:global(.dark) .glass {
		--ice: oklch(84% 0.1 209);
		--iris: oklch(74% 0.13 291);
		--pearl: oklch(88% 0.08 316);
	}
	.glass > div {
		position: absolute;
		inset: 0;
		opacity: 0.55;
	}
	.ice {
		background:
			radial-gradient(ellipse 23% 31% at 33% 55%, var(--ice), transparent),
			radial-gradient(ellipse 31% 25% at 77% 18%, var(--blue), transparent),
			radial-gradient(ellipse 26% 40% at 90% 85%, var(--ice), transparent);
	}
	.iris {
		background:
			radial-gradient(ellipse 35% 31% at 58% 38%, var(--iris), transparent),
			radial-gradient(ellipse 24% 42% at 12% 16%, var(--blue), transparent),
			radial-gradient(ellipse 27% 26% at 41% 90%, var(--iris), transparent);
	}
	.pearl {
		background:
			radial-gradient(ellipse 15% 27% at 68% 59%, var(--pearl), transparent),
			radial-gradient(ellipse 21% 25% at 41% 31%, var(--ice), transparent),
			radial-gradient(ellipse 22% 27% at 17% 76%, var(--blue), transparent);
	}
	@keyframes illuminate {
		0%,
		100% {
			opacity: 0.08;
		}
		42% {
			opacity: 0.95;
		}
		72% {
			opacity: 0.36;
		}
	}
	@media (prefers-reduced-motion: no-preference) {
		.ice {
			animation: illuminate 7.7s ease-in-out -2.6s infinite;
		}
		.iris {
			animation: illuminate 9.3s ease-in-out -6s infinite;
		}
		.pearl {
			animation: illuminate 6.1s ease-in-out -0.4s infinite;
		}
	}

	span:not(.sr-only) {
		padding: var(--space-4);
		background: radial-gradient(ellipse at bottom left, var(--color-surface) 15%, transparent 76%);
	}
	.compact {
		position: relative;
		display: inline-grid;
		background: transparent;
		font-size: var(--font-size-sm);
	}
	.compact span {
		padding: 0;
		background: none;
		animation: breathe 3.8s ease-in-out infinite;
	}
	@keyframes breathe {
		50% {
			opacity: 0.78;
		}
	}
	@media (prefers-reduced-motion: no-preference) {
		.generation:not(.loading) {
			animation: appear 0.4s ease-out both;
		}
	}
	@keyframes appear {
		from {
			opacity: 0;
		}
	}
	@media (prefers-reduced-motion: reduce) {
		.compact span {
			animation: none;
		}
	}
</style>
