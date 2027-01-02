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
		value = $bindable(),
		id,
		label,
		placeholder
	}: { value: string; id: string; label: string; placeholder: string } = $props();
	const items = $derived([
		...new Set(
			value
				.split(',')
				.map((v) => v.trim())
				.filter(Boolean)
		)
	]);
</script>

<label for={id}>{label}</label>
<input {id} {placeholder} type="text" bind:value />
<small>Separate entries with commas. Select a label below to remove it.</small>
<div>
	{#each items as item (item)}
		<button
			type="button"
			aria-label={'Remove ' + item}
			onclick={() => (value = items.filter((v) => v !== item).join(', '))}>{item} ×</button
		>
	{/each}
</div>

<style>
	label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
	}
	input {
		width: 100%;
		color: inherit;
		background: var(--color-surface-sunken);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		padding: var(--space-2);
		font-size: var(--font-size-sm);
	}
	small {
		color: var(--color-text-secondary);
	}
	div {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
	}
	button {
		border: 0;
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		color: inherit;
		padding: var(--space-1) var(--space-2);
		cursor: pointer;
		overflow-wrap: anywhere;
	}
</style>
