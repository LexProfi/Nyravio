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
	import { SvelteMap, SvelteURLSearchParams } from 'svelte/reactivity';
	import { onDestroy, untrack } from 'svelte';
	import { api } from '#lib/api/client.ts';
	import Button from '../Button.svelte';
	type Item = {
		id: string;
		name: string;
		reported?: number;
		running?: number;
		output?: number;
		embeddingOnly: boolean;
		capabilities?: string[];
	};
	type Page = { items: Item[]; status: string; partial: boolean; cursor?: string };
	let {
		index,
		multiple = false,
		local,
		selected,
		onpick,
		oninvalidate,
		onlimit
	}: {
		index: number;
		multiple?: boolean;
		local: boolean;
		selected: string;
		onpick: (id: string, name: string) => void;
		oninvalidate?: () => void;
		onlimit: (value: string, kind?: 'context' | 'output') => void;
	} = $props();
	let ollama = $state(false),
		query = $state(''),
		busy = $state(false),
		error = $state('');
	let page = $state<Page>(),
		detail = $state<Item>();
	let pending: AbortController | undefined;
	function cancel() {
		pending?.abort();
		busy = false;
	}
	onDestroy(cancel);
	let incomplete = $state(false);
	let attempted = $state('');
	$effect(() => {
		const id = selected;
		untrack(() => {
			if (detail && detail.id !== id) {
				detail = undefined;
				incomplete = false;
				attempted = '';
			}
			if (busy) cancel();
		});
	});
	function clear() {
		oninvalidate?.();
		cancel();
		page = undefined;
		detail = undefined;
		incomplete = false;
		attempted = '';
		error = '';
		query = '';
	}
	const messages: Record<string, string> = {
		UNSUPPORTED: 'Discovery unavailable on this endpoint.',
		CREDENTIAL: 'Check the connection credentials.',
		UNAUTHORIZED: 'Authentication failed.',
		FORBIDDEN: 'Catalogue access denied.',
		RESTRICTED: 'Model access restricted.',
		CHANGED: 'Connection changed. Refresh the catalogue.',
		RATE_LIMIT: 'Rate limited. Try again later.',
		TIMEOUT: 'Discovery timed out.',
		INVALID: 'Unexpected catalogue format.',
		TOO_LARGE: 'Catalogue exceeds the response limit.'
	};
	async function load(item?: Item, cursor?: string) {
		cancel();
		const request = new AbortController();
		pending = request;
		busy = true;
		error = '';
		const params = new SvelteURLSearchParams({ ollama: String(ollama) });
		if (cursor) params.set('cursor', cursor);
		if (item) params.set('id', item.id);
		const initial = selected;
		try {
			const data = await api.get<Page>(
				'/api/admin/llm-providers/' + index + '/models?' + params,
				false,
				request.signal
			);
			if (request.signal.aborted || (item && initial !== selected)) return;
			if (data.status !== 'OK') {
				if (
					['CHANGED', 'CREDENTIAL', 'UNAUTHORIZED', 'FORBIDDEN', 'RESTRICTED'].includes(data.status)
				)
					clear();
				error = messages[data.status] ?? 'Catalogue unavailable.';
				return;
			}
			if (item) {
				const row = data.items[0];
				if (!row || row.id !== item.id) {
					error = messages.INVALID;
					return;
				}
				attempted = row.id;
				pick(
					{
						...row,
						name: row.name === row.id ? item.name : row.name,
						reported: row.reported ?? item.reported,
						output: row.output ?? item.output
					},
					data.partial
				);
				return;
			}
			const merged = new SvelteMap((cursor ? page?.items : [])?.map((i) => [i.id, i]));
			for (const row of data.items) merged.set(row.id, row);
			page = {
				...data,
				items: Array.from(merged.values()),
				partial: data.partial || Boolean(cursor && page?.partial)
			};
		} catch {
			if (!request.signal.aborted) error = 'Catalogue unavailable.';
		} finally {
			if (!request.signal.aborted) busy = false;
		}
	}
	function pick(item: Item, partial = false) {
		incomplete = partial;
		if (!multiple && item.embeddingOnly) {
			error = 'Embedding models cannot be used for chat.';
			return;
		}
		if (attempted !== item.id) attempted = '';
		detail = item;
		onpick(item.id, item.name);
	}
</script>

<div class="browser">
	{#if local}<label
			><input type="checkbox" bind:checked={ollama} onchange={clear} /> Ollama native API</label
		>
		<small
			>{ollama
				? 'Use the Ollama server root for model details and running context.'
				: 'Using OpenAI-compatible API. Select Ollama native API for an Ollama server root.'}</small
		>{/if}
	<div>
		<Button type="button" size="sm" variant="secondary" onclick={() => load()} disabled={busy}
			>{page ? 'Refresh' : 'Browse models'}</Button
		>
		{#if busy}<span role="status">Loading models…</span><Button
				type="button"
				size="sm"
				variant="ghost"
				onclick={cancel}>Cancel</Button
			>{/if}
	</div>
	{#if error}<span role="alert">{error} Enter model ID manually.</span>{/if}
	{#if page}
		<input
			type="search"
			placeholder="Search models"
			aria-label="Search models"
			bind:value={query}
		/>
		<div class="rows">
			{#each page.items.filter((i) => (i.name + ' ' + i.id)
					.toLowerCase()
					.includes(query.trim().toLowerCase())) as item (item.id)}
				<button
					type="button"
					aria-pressed={multiple
						? selected
								.split(',')
								.map((v) => v.trim())
								.includes(item.id)
						: undefined}
					disabled={busy || (!multiple && item.embeddingOnly)}
					onclick={() => {
						if (ollama && !multiple) return load(item);
						if (detail?.id === item.id) pick(detail, incomplete);
						else pick(item);
					}}
					>{item.id}{item.name !== item.id ? ' · ' + item.name : ''}{item.embeddingOnly
						? ' (embeddings)'
						: ''}</button
				>
			{:else}<span>{page.items.length ? 'No matches' : 'Empty catalogue'}</span>{/each}
		</div>
		{#if page.partial || page.cursor}Partial results{/if}
		{#if page.cursor}<Button
				type="button"
				size="sm"
				variant="secondary"
				disabled={busy}
				onclick={() => load(undefined, page?.cursor)}>Load more</Button
			>{/if}
	{/if}
	{#if !multiple && detail && detail.id === selected}
		<span role="status"
			>Detected {ollama ? 'architecture' : 'provider input'} limit · {detail.reported ??
				'Unknown'}{ollama
				? ' · Running context ' + (detail.running ?? 'Unknown')
				: ''}{detail.output ? ' · Provider output limit ' + detail.output : ''}{detail.capabilities
				?.length
				? ' · Reported: ' + detail.capabilities.join(', ')
				: ''}{incomplete ? ' · Partial metadata' : ''}</span
		>
		{#if !ollama && attempted !== detail.id && (!detail.reported || !detail.output)}
			<Button
				type="button"
				size="sm"
				variant="secondary"
				disabled={busy}
				onclick={() => load(detail)}>Get model details</Button
			>
		{/if}
		{#if detail.output}<Button
				type="button"
				size="sm"
				variant="secondary"
				disabled={busy}
				onclick={() => onlimit(String(detail?.output), 'output')}>Use output limit</Button
			>{/if}
		{#if detail.reported}<Button
				type="button"
				size="sm"
				variant="secondary"
				disabled={busy}
				onclick={() => onlimit(String(detail?.reported))}
				>{ollama ? 'Use architecture limit' : 'Use input limit as window cap'}</Button
			>{/if}
		{#if detail.running}<Button
				disabled={busy}
				type="button"
				size="sm"
				variant="secondary"
				onclick={() => onlimit(String(detail?.running))}>Use running context</Button
			>{/if}
	{/if}
</div>

<style>
	.rows button[aria-pressed='true']::before {
		content: '✓ ';
		color: var(--color-accent);
	}
	.browser {
		display: grid;
		gap: var(--space-2);
		min-width: 0;
		font-size: var(--font-size-sm);
	}
	.rows {
		display: grid;
		max-height: 10rem;
		overflow: auto;
	}
	.rows button,
	input[type='search'] {
		background: transparent;
		color: inherit;
		text-align: left;
		padding: var(--space-2);
		border: 1px solid var(--color-border);
		border-radius: var(--radius-md);
		overflow-wrap: anywhere;
		min-width: 0;
	}
	.rows button:hover {
		background: var(--color-bg-hover);
	}
</style>
