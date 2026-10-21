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
	import type { ProjectMember } from '#lib/projects/types.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import Spinner from './Spinner.svelte';
	import EmptyState from './EmptyState.svelte';
	import Button from './Button.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';

	let {
		members,
		ownerId,
		isLoading = false,
		onadd,
		onremove
	}: {
		members: ProjectMember[];
		ownerId: string;
		isLoading?: boolean;
		onadd?: () => void;
		onremove?: (userId: string) => void;
	} = $props();

	let removingMember: ProjectMember | null = $state(null);

	const isOwner = $derived(authService.user?.id === ownerId);
	const currentUserId = $derived(authService.user?.id);

	function confirmRemove() {
		if (removingMember && onremove) {
			onremove(removingMember.userId);
		}
		removingMember = null;
	}
</script>

<div class="member-list">
	{#if isOwner && onadd}
		<div class="member-actions">
			<Button variant="primary" size="sm" onclick={onadd}>Add member</Button>
		</div>
	{/if}

	{#if isLoading}
		<div class="loading-state" role="status">
			<Spinner size="md" />
		</div>
	{:else if members.length === 0}
		<EmptyState
			heading="No members yet"
			description="Only you are in this project. Add members to collaborate."
		/>
	{:else}
		<div class="members" role="list">
			{#each members as member (member.id)}
				<div class="member-row" role="listitem">
					<div class="member-avatar">
						{member.userId.charAt(0).toUpperCase()}
					</div>
					<div class="member-info">
						<span class="member-name">
							{member.userId}
							{#if member.userId === currentUserId}
								<span class="you-badge">(you)</span>
							{/if}
						</span>
						<span class="member-role">{member.roleLabel}</span>
					</div>
					{#if member.userId === ownerId}
						<span class="owner-indicator">Owner</span>
					{:else if isOwner && onremove}
						<button
							class="remove-btn"
							onclick={() => (removingMember = member)}
							aria-label="Remove member {member.userId}"
						>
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
								<path d="M18 6 6 18" />
								<path d="m6 6 12 12" />
							</svg>
						</button>
					{/if}
				</div>
			{/each}
		</div>
	{/if}
</div>

<ConfirmDialog
	open={removingMember !== null}
	title="Remove member"
	message="This member will lose access to the project. They can be re-added later."
	confirmLabel="Remove"
	variant="destructive"
	onconfirm={confirmRemove}
	oncancel={() => (removingMember = null)}
/>

<style>
	.member-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.member-actions {
		display: flex;
		justify-content: flex-end;
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-8) 0;
	}

	.members {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.member-row {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		padding: var(--space-3);
		border-radius: var(--radius-md);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.member-row:hover {
		background: var(--color-state-hover-bg);
	}

	.member-avatar {
		width: var(--space-8);
		height: var(--space-8);
		border-radius: var(--radius-full);
		background-color: var(--color-accent-subtle-bg);
		color: var(--color-accent);
		display: flex;
		align-items: center;
		justify-content: center;
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		flex-shrink: 0;
	}

	.member-info {
		display: flex;
		flex-direction: column;
		min-width: 0;
		flex: 1;
	}

	.member-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.you-badge {
		color: var(--color-text-tertiary);
		font-weight: var(--font-weight-normal);
	}

	.member-role {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.owner-indicator {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-accent);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		flex-shrink: 0;
	}

	.remove-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: none;
		background: none;
		color: var(--color-text-tertiary);
		cursor: pointer;
		border-radius: var(--radius-md);
		flex-shrink: 0;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.remove-btn:hover {
		color: var(--color-interactive-destructive);
		background: var(--color-feedback-error-bg);
	}

	.remove-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.member-row,
		.remove-btn {
			transition: none;
		}
	}
</style>
