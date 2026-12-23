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
	import { onMount } from 'svelte';
	import { api } from '#lib/api/client.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import Button from './Button.svelte';

	const path = '/api/preferences/conversation-search';
	type Permission = { enabled: boolean };
	let allowed = $state<boolean | null>(null);
	let busy = $state(true);
	let error = $state('');

	async function sync(change?: boolean) {
		const guard = authService.createSessionGuard();
		busy = true;
		error = '';
		try {
			const state =
				change === undefined
					? await api.get<Permission>(path)
					: await api.put<Permission>(path, { enabled: change });
			if (guard.isValid()) allowed = state.enabled;
		} catch {
			if (guard.isValid()) {
				allowed = null;
				error = 'Could not confirm your conversation search setting.';
			}
		} finally {
			if (guard.isValid()) busy = false;
		}
	}

	onMount(() => {
		void sync();
	});
</script>

<section aria-labelledby="conversation-search-label">
	<h3 id="conversation-search-label">Search previous conversations</h3>
	<p id="conversation-search-description">
		Allow the model to find and read excerpts from your other chats in the same project, or other
		unassigned chats outside projects. Excerpts are sent to the selected model provider.
	</p>
	{#if error}
		<p role="alert">{error}</p>
		<Button variant="secondary" size="sm" onclick={() => sync()}>Check again</Button>
	{:else}
		<label>
			<input
				type="checkbox"
				aria-describedby="conversation-search-description"
				disabled={busy || allowed === null}
				checked={allowed === true}
				onchange={() => sync(!allowed)}
			/>
			Allow conversation search
		</label>
	{/if}
</section>

<style>
	section {
		display: grid;
		gap: var(--space-2);
	}
	h3,
	p {
		margin: 0;
	}
	h3 {
		font-size: var(--font-size-sm);
	}
	p {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}
	label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		cursor: pointer;
	}
</style>
