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
	import { goto } from '$app/navigation';
	import { tick } from 'svelte';
	import { api } from '#lib/api/client.ts';
	import { DOCUMENT_CITATION_URL } from '#lib/chat/markdown.ts';
	import {
		count,
		describeAction,
		groupContext,
		webEvidence,
		type AnswerContext,
		type Passage,
		type ConversationAnchor
	} from '#lib/chat/transparency.ts';
	import type { ResponseProvenance, WebSource } from '#lib/chat/types.ts';
	import SourceCard from './SourceCard.svelte';

	let {
		partial = false,
		sources,
		html,
		proof,
		messageId,
		threadId
	}: {
		partial?: boolean;
		sources: WebSource[];
		html: string;
		proof?: ResponseProvenance;
		messageId: string;
		threadId: string;
	} = $props();
	const id = $props.id();
	let expanded = $state(false);
	let all = $state(false);
	let focus = $state<number | string>();
	let root = $state<HTMLElement>();
	let details = $state<AnswerContext>();
	let failed = $state(false);
	let revision = $state(0);
	let excerpt = $state<{ path: string; text: string; source: boolean }>();
	let request = $state<AbortController>();
	const lastLabel = $derived(proof?.limited ? 'Last recorded request' : 'Final request');
	const earlierLabel = $derived(proof?.limited ? 'Earlier recorded request' : 'Earlier only');
	const last = $derived(proof?.rounds.at(-1));
	const evidence = $derived(webEvidence(sources, html, proof));
	const actions = $derived(proof?.activity ?? []);
	const hasDocs = $derived(proof?.rounds.some((r) => r.documents > 0));
	const hasChats = $derived(proof?.rounds.some((r) => r.conversations > 0));
	const protectedContext = $derived(hasDocs || hasChats);
	const missing = $derived(
		details &&
			proof?.rounds.some(
				(r) =>
					r.documents >
						(details?.documents.filter((d) => d.rounds.includes(r.number)).length ?? 0) ||
					r.conversations >
						(details?.conversations.filter((c) => c.rounds.includes(r.number)).length ?? 0)
			)
	);
	const memories = $derived(proof?.rounds.filter((r) => r.memory || r.recalled) ?? []);
	const groups = $derived(
		groupContext(details ?? { documents: [], conversations: [] }, last?.number ?? 0)
	);
	const cited = $derived(details?.documents.filter((d) => d.cited) ?? []);
	const summary = $derived.by(() => {
		const web = evidence.cited.length
			? count(evidence.cited.length, hasDocs ? 'web source' : 'source')
			: sources.length
				? count(sources.length, 'web result')
				: '';
		const types = [
			hasDocs ? 'Documents' : '',
			hasChats ? 'Conversations' : '',
			memories.length ? 'Memory' : ''
		].filter(Boolean);
		const context = types.length > 1 ? 'Context' : types[0];
		const parts = [web, context, actions.length ? count(actions.length, 'action') : ''].filter(
			Boolean
		);
		if (context === 'Memory' && last?.memory && parts.length < 3)
			parts.splice(web ? 2 : 1, 0, count(last.memory, 'fact'));
		if (proof?.limited) return { full: 'Partial history', short: 'Partial history' };
		const full = parts.join(' · ');
		const short = [
			web && (evidence.cited.length ? 'Sources' : 'Results'),
			context && 'Context',
			actions.length ? 'Activity' : ''
		]
			.filter(Boolean)
			.join(' · ');
		return { full, short: full.length > 28 ? short : full };
	});

	function clear() {
		request?.abort();
		request = undefined;
		excerpt = undefined;
		details = undefined;
		failed = false;
	}
	function close() {
		expanded = false;
		focus = undefined;
		all = false;
		clear();
	}
	$effect(() => {
		if (!expanded || !protectedContext) return;
		void revision;
		const controller = new AbortController();
		void api
			.get<AnswerContext>(
				'/api/threads/' +
					encodeURIComponent(threadId) +
					'/messages/' +
					encodeURIComponent(messageId) +
					'/context',
				false,
				AbortSignal.any([controller.signal, AbortSignal.timeout(15000)])
			)
			.then(
				(value) => {
					if (!controller.signal.aborted && !failed) details = value;
				},
				() => {
					if (!controller.signal.aborted) failed = true;
				}
			);
		return () => controller.abort();
	});
	function refresh() {
		if (expanded && protectedContext) {
			clear();
			revision++;
		}
	}
	function go(c: ConversationAnchor) {
		const { threadId, messageId, projectId } = c;
		void goto('/chat/' + encodeURIComponent(threadId), {
			state: { conversationHit: { threadId, messageId, projectId } }
		});
	}
	async function open(path: string, source = true) {
		if (!DOCUMENT_CITATION_URL.test(path)) return;
		request?.abort();
		if (excerpt?.path === path && excerpt.source === source) {
			excerpt = undefined;
			return;
		}
		const controller = (request = new AbortController());
		excerpt = { path, source, text: 'Loading source…' };
		try {
			const result = await api.get<{ text: string }>(
				path,
				false,
				AbortSignal.any([controller.signal, AbortSignal.timeout(15000)])
			);
			if (!controller.signal.aborted) excerpt = { path, source, text: result.text };
		} catch {
			if (!controller.signal.aborted) {
				details = undefined;
				failed = true;
				excerpt = undefined;
			}
		}
	}
	$effect(() => () => request?.abort());
	export function reveal(target: number | string) {
		focus = target;
		expanded = true;
		all = true;
		if (typeof target === 'string' && (excerpt?.path !== target || !excerpt.source))
			void open(target);
	}
	$effect(() => {
		if (focus === undefined || !expanded) return;
		void details;
		const timer = setTimeout(() => {
			focus = undefined;
		}, 2600);
		void tick().then(() => {
			const item = root?.querySelector<HTMLElement>('.highlighted');
			item?.scrollIntoView({
				block: 'nearest',
				behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth'
			});
			item?.querySelector<HTMLElement>('a,button')?.focus({ preventScroll: true });
		});
		return () => clearTimeout(timer);
	});
</script>

<svelte:window onfocus={refresh} />
{#snippet passage(d: Passage, source: boolean)}
	<div class:highlighted={source && focus === d.path}>
		<button
			class="link"
			type="button"
			aria-expanded={excerpt?.path === d.path && excerpt.source === source}
			onclick={() => open(d.path, source)}
		>
			{source ? d.fileName + ' · ' : ''}Characters {d.start + 1}–{d.end}</button
		>
		{#if !source}<small>{d.rounds.includes(last?.number ?? 0) ? lastLabel : earlierLabel}</small
			>{/if}
		{#if excerpt?.path === d.path && source === excerpt.source}<blockquote aria-live="polite">
				{excerpt.text}
			</blockquote>{/if}
	</div>
{/snippet}
{#snippet card(source: WebSource)}
	<div class:highlighted={focus === source.index} id={'source-' + messageId + '-' + source.index}>
		<SourceCard {source} expanded={all} />
	</div>
{/snippet}
{#if summary.full}
	<section class="source-panel" bind:this={root} aria-label="Answer details">
		<button
			type="button"
			class="source-toggle"
			aria-expanded={expanded}
			aria-controls={expanded ? id : undefined}
			onclick={() => (expanded ? close() : (expanded = true))}
		>
			<svg
				width="14"
				height="14"
				viewBox="0 0 24 24"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				aria-hidden="true"><path d="m9 6 6 6-6 6" /></svg
			>
			<span class="full">{summary.full}</span><span class="short">{summary.short}</span>
		</button>
		{#if expanded}
			<div class="details" {id}>
				{#if proof?.limited}<p>Only part of this answer’s history is available.</p>{/if}
				{#if failed}<p role="status">
						Source unavailable. <button class="link" type="button" onclick={refresh}>Retry</button>
					</p>
				{:else if protectedContext && !details}<p role="status">Loading context…</p>
				{:else if missing}<p>Some context is no longer available.</p>{/if}
				{#if evidence.cited.length || cited.length}
					<h4>Sources</h4>
					{#each evidence.cited.slice(0, all ? undefined : 4) as source (source.index)}{@render card(
							source
						)}{/each}
					{#each cited.slice(0, all ? undefined : Math.max(0, 4 - evidence.cited.length)) as doc (doc.path)}{@render passage(
							doc,
							true
						)}{/each}
				{/if}
				{#if sources.length || evidence.found || memories.length || groups.documents.length || groups.conversations.length}
					<h4>Context</h4>
					{#if proof}<p>
							Provided to the model. Inclusion alone does not establish support for a claim.
						</p>{/if}
					{#if groups.documents.length}
						<strong>Documents · {groups.finalDocuments} in {lastLabel.toLowerCase()}</strong>
						{#each groups.documents as group (group[0].path)}
							<div class="group">
								{group[0].fileName} · {count(group.length, 'excerpt')}
								{#each group as d (d.path)}{@render passage(d, false)}{/each}
							</div>
						{/each}
					{/if}
					{#if sources.length || evidence.found}
						<strong
							>Web · {proof
								? (evidence.returned == null
										? evidence.found + ' found · '
										: evidence.returned + ' returned · ' + evidence.found + ' usable · ') +
									sources.length +
									' provided · ' +
									evidence.final.size +
									' in ' +
									lastLabel.toLowerCase()
								: 'Saved results'} · {evidence.cited.length} cited</strong
						>
						{#if proof}<p>
								{lastLabel} · {[...evidence.final].map((i) => '[' + i + ']').join(' ') || 'None'}
							</p>
							{#if sources.some((s) => !evidence.final.has(s.index))}<p>
									{earlierLabel} · {sources
										.filter((s) => !evidence.final.has(s.index))
										.map((s) => '[' + s.index + ']')
										.join(' ')}
								</p>{/if}{/if}
						{#each evidence.other.slice(0, all ? undefined : 3) as source (source.index)}{@render card(
								source
							)}{/each}
					{/if}
					{#if memories.length}<strong>Personal memory</strong>
						{#each memories as m (m.number)}
							<p>
								{m.number === last?.number ? lastLabel : 'Request ' + m.number} · {count(
									m.memory,
									'automatic fact'
								)} · {m.recalled} from search
							</p>
						{/each}{/if}
					{#if groups.conversations.length}<strong
							>{count(groups.conversations.length, 'conversation')}</strong
						>
						{#each groups.conversations as group (group[0].threadId)}
							<div class="group">
								{group[0].title || 'Untitled conversation'}
								{#each group as c, i (c.messageId)}<div>
										<button class="link" type="button" onclick={() => go(c)}
											>Open message{group.length > 1 ? ' ' + (i + 1) : ''}</button
										><small>{c.rounds.includes(last?.number ?? 0) ? lastLabel : earlierLabel}</small
										>
									</div>{/each}
							</div>
						{/each}{/if}
				{/if}
				{#if evidence.cited.length + cited.length > 4 || evidence.other.length > 3 || sources.some((s) => s.content.length > 200)}
					<button class="link" type="button" onclick={() => (all = !all)}
						>{all ? 'Show less' : 'Show all'}</button
					>
				{/if}
				{#if actions.length}
					<h4>Activity</h4>
					{#if actions.length > 1}<p>Actions may overlap.</p>{/if}
					<ul>
						{#each actions as a, i (i)}
							{@const action = describeAction(a)}
							{@const position =
								a.position ?? (a.afterPrefix ? 'AFTER' : partial ? 'UNKNOWN' : null)}
							<li>
								<svg
									width="14"
									height="14"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									aria-hidden="true"
								>
									<circle cx="12" cy="12" r="9" /><path
										d={a.outcome === 'completed'
											? 'm8 12 3 3 5-6'
											: a.outcome === 'empty'
												? 'M8 12h8'
												: 'M12 7v6m0 3v1'}
									/></svg
								>
								<span
									>{action.label}{#if a.outcome !== 'completed' || position}
										· {action.outcome}{/if}{#if position}
										<small
											>{position === 'AFTER'
												? 'After saved text'
												: position === 'WITHIN'
													? 'Within saved text'
													: 'Timing unknown'}</small
										>{/if}</span
								>
								{#if action.duration}<time>{action.duration}</time>{/if}
							</li>
						{/each}
					</ul>
				{/if}
			</div>
		{/if}
	</section>
{/if}

<style>
	.source-panel {
		container-type: inline-size;
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		line-height: 1.55;
		overflow-wrap: anywhere;
		max-width: 100%;
		min-width: 0;
	}
	button {
		font: inherit;
		cursor: pointer;
		text-align: left;
		background: transparent;
		border: none;
		color: inherit;
		padding: 0;
		overflow-wrap: anywhere;
	}
	.source-toggle,
	li {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		min-height: 26px;
	}
	.source-toggle {
		max-width: 100%;
		border-radius: var(--radius-sm);
		transition: color var(--duration-fast);
	}
	.short {
		display: none;
	}
	@container (max-width: 22rem) {
		.full {
			display: none;
		}
		.short {
			display: inline;
		}
	}
	.source-toggle:hover,
	.link:hover {
		color: var(--color-text-primary);
	}
	svg,
	time {
		flex-shrink: 0;
	}
	svg {
		transition: transform var(--duration-fast);
	}
	.source-toggle[aria-expanded='true'] svg {
		transform: rotate(90deg);
	}
	.details {
		padding: 0 var(--space-2) var(--space-2) var(--space-3);
		border-left: 1px solid var(--color-border-default);
		animation: reveal var(--duration-fast) var(--ease-out);
	}
	@keyframes reveal {
		from {
			opacity: 0;
			transform: translateY(-3px);
		}
	}
	h4,
	strong {
		display: block;
		margin: var(--space-3) 0 var(--space-1);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}
	h4 {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
	}
	p,
	ul {
		margin: 0 0 var(--space-1);
		padding: 0;
	}
	.group {
		padding-block: var(--space-1);
	}
	time {
		margin-left: auto;
		font-variant-numeric: tabular-nums;
	}
	.highlighted {
		background: var(--color-accent-subtle);
		border-radius: var(--radius-md);
		scroll-margin-block: var(--space-4);
	}
	small {
		margin-left: var(--space-2);
		font-size: inherit;
	}
	.link {
		color: var(--color-accent-default);
		min-height: 26px;
	}
	blockquote {
		margin: var(--space-2) 0;
		white-space: pre-wrap;
	}
	@media (pointer: coarse) {
		button,
		.source-toggle,
		.link {
			min-height: 44px;
		}
	}
	@media (prefers-reduced-motion: reduce) {
		.details {
			animation: none;
		}
		svg,
		.source-toggle {
			transition: none;
		}
	}
</style>
