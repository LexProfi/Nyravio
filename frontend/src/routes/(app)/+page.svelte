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
	import { untrack } from 'svelte';
	import { afterNavigate, goto } from '$app/navigation';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { corpusStore } from '#lib/corpus/store.svelte.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import { parseCapabilities, type UserFacingCapability } from '#lib/model/types.ts';
	import ChatComposer from '#lib/components/ChatComposer.svelte';
	import ModelPicker from '#lib/components/ModelPicker.svelte';
	import KnowledgeSourcesBar from '#lib/components/KnowledgeSourcesBar.svelte';
	import SystemReadinessBanner from '#lib/components/SystemReadinessBanner.svelte';
	import { toast } from 'svelte-sonner';

	const SUGGESTED_PROMPTS = [
		'Summarize a document',
		'Write and run code',
		'Research a topic with web search',
		'Explain a concept in depth',
		'Brainstorm ideas'
	];

	const CAPABILITY_HINTS: { capability: UserFacingCapability; label: string }[] = [
		{ capability: 'Vision', label: 'Attach files' },
		{ capability: 'Web', label: 'Search the web' },
		{ capability: 'Code', label: 'Run code' },
		{ capability: 'Image gen', label: 'Generate images' }
	];

	const userId = $derived(authService.user?.id);
	const draftContext = $derived(
		projectStore.activeContext.type === 'project'
			? 'new:' + projectStore.activeContext.projectId
			: 'new:personal'
	);
	let composerKey = $state(0);

	afterNavigate(({ from, to }) => {
		if (from?.url.pathname === '/' && to?.url.pathname === '/') {
			chatStore.beginNewConversation();
			composerPrefill = null;
			composerKey++;
		}
	});
	let composerPrefill = $state<{ context: string; text: string } | null>(null);

	const activeCapabilities = $derived.by(() => {
		const model =
			modelStore.selectedModel ?? modelStore.personalDefaultModel ?? modelStore.defaultModel;
		if (!model) return CAPABILITY_HINTS;
		const parsed = parseCapabilities(model.capabilities);
		return CAPABILITY_HINTS.filter((h) => parsed.includes(h.capability));
	});

	$effect(() => {
		if (!userId) return;
		const ctx = projectStore.activeContext;
		const projectId = ctx.type === 'project' ? ctx.projectId : undefined;
		untrack(() => {
			chatStore.beginNewConversation();
			composerKey++;
			composerPrefill = null;
			void corpusStore.loadKnowledgeSources(projectId);
		});
		return () => {
			corpusStore.clearKnowledgeSources();
			chatStore.cancelConversationStart();
		};
	});

	function handlePromptClick(text: string) {
		composerPrefill = null;
		const context = draftContext;
		queueMicrotask(() => {
			composerPrefill = { context, text };
		});
	}

	async function handleSend(
		content: string,
		fileIds?: string[],
		systemComponent?: string,
		webSearchEnabled?: boolean
	) {
		if (chatStore.isCreatingConversation) return false;
		if (!modelStore.canGenerate) {
			toast.error(modelStore.guidance.message);
			return false;
		}
		try {
			const threadId = await chatStore.startConversation(
				content,
				fileIds,
				systemComponent,
				webSearchEnabled
			);
			if (!threadId) return false;
			goto(`/chat/${threadId}`, { replaceState: true });
			return true;
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to start conversation');
			return false;
		}
	}
</script>

<div class="new-chat">
	<SystemReadinessBanner />
	<div class="new-chat-hero">
		<h1 class="new-chat-heading">
			{modelStore.canGenerate ? 'How can I help you?' : 'Your workspace'}
		</h1>
		{#if modelStore.canGenerate}<p class="new-chat-hint">Start a conversation with Nyravio</p>{/if}
		<div class="new-chat-model">
			<ModelPicker />
		</div>
	</div>

	{#if modelStore.canGenerate}<div class="prompt-pills" role="group" aria-label="Suggested prompts">
			{#each SUGGESTED_PROMPTS as prompt (prompt)}
				<button type="button" class="prompt-pill" onclick={() => handlePromptClick(prompt)}>
					{prompt}
				</button>
			{/each}
		</div>
	{/if}
	{#if activeCapabilities.length > 0}
		<div class="capability-hints" aria-label="Available capabilities">
			{#each activeCapabilities as hint (hint.capability)}
				<div class="capability-hint">
					<svg
						width="16"
						height="16"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						stroke-linecap="round"
						stroke-linejoin="round"
						aria-hidden="true"
					>
						{#if hint.capability === 'Vision'}
							<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
							<circle cx="12" cy="12" r="3" />
						{:else if hint.capability === 'Web'}
							<circle cx="12" cy="12" r="10" />
							<line x1="2" y1="12" x2="22" y2="12" />
							<path
								d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"
							/>
						{:else if hint.capability === 'Code'}
							<polyline points="16 18 22 12 16 6" />
							<polyline points="8 6 2 12 8 18" />
						{:else if hint.capability === 'Image gen'}
							<rect x="3" y="3" width="18" height="18" rx="2" ry="2" />
							<circle cx="8.5" cy="8.5" r="1.5" />
							<polyline points="21 15 16 10 5 21" />
						{/if}
					</svg>
					<span class="capability-label">{hint.label}</span>
				</div>
			{/each}
		</div>
	{/if}

	{#if corpusStore.knowledgeSources.length > 0 || corpusStore.isLoadingKnowledgeSources}
		<div class="new-chat-sources">
			<KnowledgeSourcesBar
				sources={corpusStore.knowledgeSources}
				loading={corpusStore.isLoadingKnowledgeSources}
			/>
		</div>
	{/if}
	<div class="new-chat-composer">
		{#if userId}
			{#key JSON.stringify([userId, draftContext, composerKey])}
				<ChatComposer
					sendBlocked={!modelStore.canGenerate}
					{draftContext}
					onsend={handleSend}
					isStreaming={chatStore.isStreaming}
					disabled={chatStore.isCreatingConversation || chatStore.isStreaming}
					placeholder="Ask anything..."
					prefill={composerPrefill?.context === draftContext ? composerPrefill.text : ''}
				/>
			{/key}
		{/if}
	</div>
</div>

<style>
	.new-chat {
		display: flex;
		min-height: 0;
		overflow-y: auto;
		flex-direction: column;
		align-items: center;
		justify-content: safe center;
		height: 100%;
		padding: var(--space-4);
		gap: var(--space-6);
	}

	.new-chat-hero {
		text-align: center;
		max-width: 480px;
	}

	.new-chat-heading {
		font-size: var(--font-size-2xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.new-chat-hint {
		font-size: var(--font-size-base);
		color: var(--color-text-tertiary);
		margin: var(--space-3) 0 0;
	}

	.new-chat-model {
		display: flex;
		justify-content: center;
		margin-top: var(--space-4);
	}

	.prompt-pills {
		display: flex;
		flex-wrap: wrap;
		justify-content: center;
		gap: var(--space-2);
		max-width: 560px;
	}

	.prompt-pill {
		display: inline-flex;
		align-items: center;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-secondary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		line-height: var(--line-height-tight);
		cursor: pointer;
		white-space: nowrap;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}

	.prompt-pill:hover {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
		border-color: var(--color-border-strong);
	}

	.prompt-pill:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.capability-hints {
		display: flex;
		flex-wrap: wrap;
		justify-content: center;
		gap: var(--space-4);
	}

	.capability-hint {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		color: var(--color-text-tertiary);
	}

	.capability-label {
		font-size: var(--font-size-xs);
	}

	.new-chat-sources {
		min-width: 0;
		width: 100%;
		max-width: var(--chat-content-width);
	}

	.new-chat-composer {
		min-width: 0;
		width: 100%;
		max-width: var(--chat-content-width);
	}

	@media (max-width: 767px) {
		.new-chat {
			padding: var(--space-3);
			padding-bottom: env(safe-area-inset-bottom, var(--space-2));
			gap: var(--space-4);
		}

		.new-chat-sources,
		.new-chat-composer {
			max-width: 100%;
		}

		.prompt-pills {
			max-width: 100%;
		}

		.prompt-pill {
			font-size: var(--font-size-xs);
			padding: var(--space-1_5) var(--space-2_5);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.prompt-pill {
			transition: none;
		}
	}
</style>
