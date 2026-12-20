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
	let { label }: { label: string } = $props();
</script>

<div class="generation" role="status">
	<div class="field" aria-hidden="true">
		{#each [0, 1] as layer (layer)}
			<svg viewBox="0 0 360 164" fill="none" stroke="currentColor" stroke-width="1">
				{#each Array.from({ length: 38 }, (_, index) => index) as i (i)}
					<path
						d={`M-10 ${52 + i * 1.6} C 86 ${-48 + i * 5} 190 ${215 - i * 4} 370 ${56 + i * 1.7}`}
					/>
				{/each}
			</svg>
		{/each}
	</div>
	<span>{label}</span>
</div>

<style>
	.generation {
		display: grid;
		place-items: center;
		align-content: center;
		min-height: min(100%, 22rem);
		height: 100%;
		padding: var(--space-4);
		color: var(--color-text-secondary);
		font-size: var(--font-size-sm);
	}
	.field {
		position: relative;
		width: min(100%, 24rem);
		aspect-ratio: 360/164;
		overflow: hidden;
		mask-image: linear-gradient(90deg, transparent, black 24% 76%, transparent);
	}
	.field svg {
		overflow: visible;
		position: absolute;
		inset: 0;
		width: 100%;
		height: 100%;
		color: var(--color-accent);
		opacity: 0.72;
		animation: drift 5s ease-in-out infinite alternate;
	}
	.field svg + svg {
		color: color-mix(in oklch, var(--color-accent), mediumorchid 55%);
		animation-duration: 7s;
		animation-delay: -4s;
		scale: -1 1;
	}
	@keyframes drift {
		from {
			transform: translate(-3%, 4%) rotate(-6deg) scaleY(0.8);
		}
		to {
			transform: translate(3%, -2%) rotate(6deg) scaleY(1.04);
		}
	}
	@media (prefers-reduced-motion: reduce) {
		.field svg {
			animation: none;
		}
	}
</style>
