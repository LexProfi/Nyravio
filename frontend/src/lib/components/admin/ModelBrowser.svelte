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
	import { onDestroy } from 'svelte';
	import { api } from '#lib/api/client.ts';
	import Button from '../Button.svelte';
	type Item = {
		id: string;
		name: string;
		reported?: number;
		running?: number;
		output?: number;
		embeddingOnly: boolean;
	};
	type Page = { items: Item[]; status: string; partial: boolean; cursor?: string };
	let {
		index,
		local,
		selected,
		onpick,
		onlimit
	}: {
		index: number;
		local: boolean;
		selected: string;
		onpick: (id: string, name: string) => void;
		onlimit: (value: string) => void;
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
	function clear() {
		cancel();
		page = undefined;
		detail = undefined;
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
				error = messages[data.status] ?? 'Catalogue unavailable.';
				return;
			}
			if (item) {
				pick(data.items[0]);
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
	function pick(item: Item) {
		if (item.embeddingOnly) {
			error = 'Embedding models cannot be used for chat.';
			return;
		}
		detail = item;
		onpick(item.id, item.name);
	}
</script>

<div class="browser">
	{#if local}<label
			><input type="checkbox" bind:checked={ollama} onchange={clear} /> Ollama API (server root)</label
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
					disabled={busy || item.embeddingOnly}
					onclick={() => (ollama ? load(item) : pick(item))}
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
	{#if detail && detail.id === selected}
		<span role="status"
			>Detected {ollama ? 'model' : 'input'} limit · {detail.reported ?? 'Unknown'}{ollama
				? ' · Running context ' + (detail.running ?? 'Unknown')
				: ''}{detail.output ? ' · Output ' + detail.output : ''}</span
		>
		{#if detail.running}<Button
				type="button"
				size="sm"
				variant="secondary"
				onclick={() => onlimit(String(detail?.running))}>Use running context</Button
			>{/if}
	{/if}
</div>

<style>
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
