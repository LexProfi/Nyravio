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
	import { api } from '#lib/api/client.ts';
	let { context, output }: { context: string; output: string } = $props();
	type Budget = { global: number; effective: number; reserve: number; input: number };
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

<small aria-live="polite">
	{#if !Number(context)}Inherited window. The global limit may exceed the model’s capacity.{/if}
	{#if budget}
		Global {budget.global} · Effective {budget.effective} · Response reserve {budget.reserve} · Input
		budget {budget.input} tokens before instructions and tools.{:else if error}Budget unavailable.{/if}
</small>
