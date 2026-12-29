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
	import type { ModelSource } from './model-source.svelte.ts';
	import { api } from '#lib/api/client.ts';
	let { context, output, source }: { context: string; output: string; source: ModelSource } =
		$props();
	type Budget = {
		global: number;
		effective: number;
		reserve: number;
		automaticMaximum: number;
		generationTarget: number;
		input: number;
	};
	let budget = $state<Budget>(),
		error = $state(false);
	$effect(() => {
		const windowSize = Number(context),
			limit = Number(output);
		budget = undefined;
		error = false;
		if (![windowSize, limit].every((v) => Number.isInteger(v) && v >= 0 && v <= 2147483647)) return;
		const request = new AbortController();
		const timer = setTimeout(async () => {
			try {
				const data = await api.get<Budget>(
					'/api/admin/llm-providers/capacity?window=' +
						windowSize +
						(limit ? '&output=' + limit : ''),
					false,
					request.signal
				);
				if (!request.signal.aborted) budget = data;
			} catch {
				if (!request.signal.aborted) error = true;
			}
		}, 350);
		return () => {
			clearTimeout(timer);
			request.abort();
		};
	});
</script>

{#if !source.existing && !context.trim()}
	<label><input type="checkbox" bind:checked={source.inherit} /> Inherit global limit</label>
{/if}
<small aria-live="polite">
	{#if source.review}<strong
			>Source changed. Review retained settings and capabilities before saving.</strong
		>
	{/if}
	{#if context.trim()}Configured context · {context} ({source.window}).
	{:else if !source.ready}Enter a context window or explicitly choose inheritance.
	{/if}
	{#if output.trim()}Maximum output · {output} ({source.output}).
	{/if}
	{#if !context.trim() && source.ready}Inherited window. The global limit may exceed the model’s
		capacity.{/if}
	{#if budget}
		Global {budget.global} · Effective {budget.effective} · Response reserve {budget.reserve} · Input
		budget {budget.input} tokens before instructions and tools.
		{#if budget.automaticMaximum}
			Automatic chat output · up to {budget.automaticMaximum} tokens.
			{#if budget.generationTarget}Server target · {budget.generationTarget}.
			{:else if budget.automaticMaximum > budget.reserve}Extra output uses only space left after
				context and tools.
			{:else if !output.trim() || !context.trim()}Set both verified limits to allow longer replies.{/if}
		{/if}{:else if error}Budget unavailable.{/if}
</small>
