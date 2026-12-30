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
	import { adminApi } from '#lib/admin/api.ts';
	import Button from '../Button.svelte';
	import { toast } from 'svelte-sonner';
	let {
		section,
		dirty,
		reload,
		version
	}: { section: string; dirty: boolean; reload: () => Promise<void>; version: string } = $props();
	let entries = $state<Awaited<ReturnType<typeof adminApi.history>>>(),
		busy = $state(false);
	let review = $state<string>();
	$effect(() => {
		if (!dirty) review = undefined;
	});
	async function compare() {
		if (busy) return;
		busy = true;
		try {
			const current = await adminApi.getConfig(section);
			review = JSON.stringify(current.value, null, 2);
		} catch (error) {
			if (error && typeof error === 'object' && 'status' in error && error.status === 404)
				review = 'No saved override';
			else toast.error('Could not load saved settings');
		} finally {
			busy = false;
		}
	}

	async function perform(reset = false) {
		if (busy) return;
		if (reset && !window.confirm('Remove the saved override and restore server defaults?')) return;
		busy = true;
		try {
			if (reset) {
				await adminApi.resetConfig(section, version);
				await reload();
				toast.success('Server defaults restored');
				entries = undefined;
			} else entries = await adminApi.history(section);
		} catch (e) {
			toast.error(e instanceof Error ? e.message : 'Could not load configuration');
		} finally {
			busy = false;
		}
	}
</script>

<div>
	<Button
		size="sm"
		variant="ghost"
		disabled={busy}
		onclick={() => (entries ? (entries = undefined) : perform())}
		>{entries ? 'Hide history' : 'Change history'}</Button
	>
	{#if ['web_search', 'speech_to_text', 'image_generation', 'background-tasks', 'personal-memory'].includes(section) && version !== 'absent'}
		<Button size="sm" variant="ghost" disabled={busy || dirty} onclick={() => perform(true)}
			>Reset saved settings</Button
		>
	{/if}
	{#if dirty}
		<Button
			size="sm"
			variant="ghost"
			disabled={busy}
			onclick={() => (review ? (review = undefined) : compare())}
			>{review ? 'Hide saved settings' : 'Review saved settings'}</Button
		>
		{#if review}
			<p>
				Saved snapshot. Your draft is unchanged. Reload before applying edits to a newer version.
			</p>
			<pre>{review}</pre>
		{/if}
	{/if}
	{#if entries}
		{#each entries as item (item)}<p>
				{new Date(item.timestamp).toLocaleString()} · {item.action} · {item.actorName ??
					'Former or system account'}
			</p>{:else}<p>No recorded changes</p>{/each}
	{/if}
</div>

<style>
	pre {
		white-space: pre-wrap;
		overflow-wrap: anywhere;
		max-height: 15rem;
		overflow: auto;
	}
</style>
