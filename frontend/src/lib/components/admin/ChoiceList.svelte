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
		options,
		value = $bindable(),
		onchange
	}: {
		label: string;
		options: string[];
		value: string;
		onchange?: (items: string[]) => void;
	} = $props();
	const chosen = $derived(
		value
			.split(',')
			.map((x) => x.trim())
			.filter(Boolean)
	);
	function toggle(item: string) {
		const items = chosen.includes(item) ? chosen.filter((x) => x !== item) : [...chosen, item];
		value = items.join(', ');
		onchange?.(items);
	}
</script>

<fieldset>
	<legend>{label}</legend>
	{#each [...new Set([...options, ...chosen])] as item (item)}
		<label
			><input
				type="checkbox"
				checked={chosen.includes(item)}
				disabled={chosen.length === 1 && chosen.includes(item) && options.includes(item)}
				onchange={() => toggle(item)}
			/>{item}{options.includes(item) ? '' : ' (unsupported)'}</label
		>
	{/each}
</fieldset>

<style>
	fieldset {
		border: 0;
		padding: 0;
		margin: 0;
		min-width: 0;
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
	}
	legend {
		margin-bottom: var(--space-2);
		font-weight: var(--font-weight-medium);
	}
	label {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		min-height: 2rem;
		overflow-wrap: anywhere;
	}
</style>
