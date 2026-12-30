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
	import type {
		ApprovalRequest,
		ApprovalDecisionType,
		TrustLevel
	} from '#lib/personalToolServers/types.ts';
	import { confirmDecision } from '#lib/personalToolServers/confirmDecision.ts';
	import { recoverApproval } from '#lib/personalToolServers/approvalApi.ts';
	import ToolApprovalPanel from './ToolApprovalPanel.svelte';
	import { chatStore } from '#lib/chat/store.svelte.ts';

	let { thread, user }: { thread: string; user: string } = $props();
	let restored = $state<ApprovalRequest>();
	const key = $derived('approval:' + user + ':' + thread);

	// Share only an opaque lookup hint. The server checks current access and supplies the live prompt.
	$effect(() => {
		const name = key;
		const id = thread;
		const streaming = chatStore.isStreaming;
		const active = chatStore.activeThreadId === id;
		const prompt = chatStore.pendingApprovals[0];
		restored = undefined;
		if (!active) return;
		if (streaming) {
			if (prompt?.expiresAt) {
				const value = prompt.approvalId;
				try {
					localStorage.setItem(name, value);
				} catch {
					return;
				}
				return () => {
					try {
						if (localStorage.getItem(name) === value) localStorage.removeItem(name);
					} catch {
						return;
					}
				};
			}
			return;
		}
		let disposed = false;
		let revision = 0;
		async function load() {
			const request = ++revision;
			try {
				const value = localStorage.getItem(name);
				const result = value ? await recoverApproval(id, value) : undefined;
				if (!disposed && revision === request) restored = result;
			} catch {
				if (!disposed && revision === request) restored = undefined;
			}
		}
		function changed(event: StorageEvent) {
			if (event.key === name) void load();
		}
		void load();
		window.addEventListener('storage', changed);
		window.addEventListener('focus', load);
		return () => {
			disposed = true;
			window.removeEventListener('storage', changed);
			window.removeEventListener('focus', load);
		};
	});

	async function decide(action: ApprovalDecisionType, grant?: TrustLevel) {
		const prompt = restored;
		if (!prompt || prompt.submitting) return;
		prompt.submitting = true;
		prompt.decisionError = undefined;
		const result = await confirmDecision(prompt, action, grant);
		if (prompt !== restored) return;
		if (result === 'unknown') {
			prompt.decisionError = 'Decision not confirmed. Try again.';
			prompt.submitting = false;
		} else restored = undefined;
	}
</script>

{#if restored}
	<ToolApprovalPanel
		approval={restored}
		onapprove={(_, grant) => decide('APPROVED', grant)}
		onreject={() => decide('REJECTED')}
		oncancelall={() => decide('CANCELLED')}
	/>
{/if}
