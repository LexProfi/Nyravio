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
	import Description from './Description.svelte';
	import RowActions from './RowActions.svelte';
	import { registerDraft } from '#lib/admin/drafts.ts';
	let baseline = $state('');
	function snapshot() {
		return JSON.stringify([formName, formDescription]);
	}
	const protect = registerDraft(
		() => showForm && baseline !== snapshot(),
		handleSave,
		() => saving
	);
	function dismiss() {
		void protect(closeForm);
	}

	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import { modalOverlay } from '#lib/components/modal-focus.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { groupApi } from '#lib/admin/groupApi.ts';
	import type { GroupResponse, GroupMemberResponse } from '#lib/admin/groupTypes.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';
	import AddMemberDialog from '../AddMemberDialog.svelte';

	let { catalogs }: { catalogs: AdminCatalogs } = $props();

	const groups = $derived(catalogs.groups.items);
	const loading = $derived(catalogs.groups.loading);
	const error = $derived(catalogs.groups.error);
	let searchQuery = $state('');

	const filteredGroups = $derived(
		groups.filter((g) => {
			if (!searchQuery.trim()) return true;
			const q = searchQuery.toLowerCase();
			return g.name.toLowerCase().includes(q) || (g.description ?? '').toLowerCase().includes(q);
		})
	);

	/* --- Create / Edit form --- */

	let showForm = $state(false);
	let editingGroup = $state<GroupResponse | null>(null);
	let formName = $state('');
	let formDescription = $state('');
	let saving = $state(false);

	const canSave = $derived(formName.trim().length > 0);
	const formTitle = $derived(editingGroup ? 'Edit group' : 'Create group');

	/* --- Delete --- */

	let deleteTargetId = $state<string | null>(null);
	let deleteTargetName = $state('');

	/* --- Members expansion --- */

	let expandedGroupId = $state<string | null>(null);
	let members = $state<GroupMemberResponse[]>([]);
	let membersLoading = $state(false);
	let memberRequestGen = 0;

	/* --- Add member dialog --- */

	let addMemberOpen = $state(false);
	let addMemberLoading = $state(false);

	onMount(() => {
		void catalogs.groups.ensure();
	});

	/* --- Form helpers --- */

	function openCreate() {
		editingGroup = null;
		formName = '';
		formDescription = '';
		baseline = snapshot();
		showForm = true;
	}

	function openEdit(group: GroupResponse) {
		editingGroup = group;
		formName = group.name;
		formDescription = group.description ?? '';
		baseline = snapshot();
		showForm = true;
	}

	function closeForm() {
		baseline = '';
		showForm = false;
		editingGroup = null;
	}

	async function handleSave() {
		if (!canSave || saving) return;
		const guard = authService.createSessionGuard();
		saving = true;
		try {
			if (editingGroup) {
				const updated = await groupApi.updateGroup(editingGroup.id, {
					name: formName.trim(),
					description: formDescription.trim() || undefined
				});
				if (!guard.isValid()) return;
				catalogs.groups.update((groups) => groups.map((g) => (g.id === updated.id ? updated : g)));
				toast.success('Group updated');
			} else {
				const created = await groupApi.createGroup({
					name: formName.trim(),
					description: formDescription.trim() || undefined
				});
				if (!guard.isValid()) return;
				catalogs.groups.update((groups) => [...groups, created]);
				toast.success('Group created');
			}
			closeForm();
		} catch (err) {
			if (!guard.isValid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to save group');
		} finally {
			if (guard.isValid()) {
				saving = false;
			}
		}
	}

	/* --- Delete --- */

	function confirmDelete(group: GroupResponse) {
		deleteTargetId = group.id;
		deleteTargetName = group.name;
	}

	async function handleDelete() {
		if (!deleteTargetId) return;
		const guard = authService.createSessionGuard();
		const id = deleteTargetId;
		deleteTargetId = null;
		try {
			await groupApi.deleteGroup(id);
			if (!guard.isValid()) return;
			catalogs.groups.update((groups) => groups.filter((g) => g.id !== id));
			if (expandedGroupId === id) {
				memberRequestGen++;
				membersLoading = false;
				addMemberOpen = false;
				addMemberLoading = false;
				expandedGroupId = null;
				members = [];
			}
			toast.success('Group deleted');
		} catch (err) {
			if (!guard.isValid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to delete group');
		}
	}

	/* --- Members expansion --- */

	async function toggleMembers(group: GroupResponse) {
		if (expandedGroupId === group.id) {
			expandedGroupId = null;
			members = [];
			return;
		}
		const guard = authService.createSessionGuard();
		const targetGroupId = group.id;
		const gen = ++memberRequestGen;
		expandedGroupId = targetGroupId;
		membersLoading = true;
		members = [];
		try {
			const result = await groupApi.listMembers(targetGroupId);
			if (!guard.isValid()) return;
			if (memberRequestGen !== gen) return;
			members = result;
		} catch (err) {
			if (!guard.isValid()) return;
			if (memberRequestGen !== gen) return;
			toast.error(err instanceof Error ? err.message : 'Failed to load members');
			expandedGroupId = null;
		} finally {
			if (guard.isValid() && memberRequestGen === gen) {
				membersLoading = false;
			}
		}
	}

	/* --- Add / remove members --- */

	async function handleAddMember(userId: string) {
		if (!expandedGroupId) return;
		const guard = authService.createSessionGuard();
		const targetGroupId = expandedGroupId;
		const gen = memberRequestGen;
		addMemberLoading = true;
		try {
			await groupApi.addMember(targetGroupId, { userId });
			const refreshed = await groupApi.listMembers(targetGroupId);
			if (!guard.isValid()) return;
			const selectionValid = expandedGroupId === targetGroupId && memberRequestGen === gen;
			catalogs.groups.update((groups) =>
				groups.map((g) => (g.id === targetGroupId ? { ...g, memberCount: g.memberCount + 1 } : g))
			);
			if (selectionValid) {
				members = refreshed;
				addMemberOpen = false;
				toast.success('Member added');
			}
		} catch (err) {
			if (!guard.isValid()) return;
			if (expandedGroupId === targetGroupId && memberRequestGen === gen) {
				toast.error(err instanceof Error ? err.message : 'Failed to add member');
			}
		} finally {
			if (guard.isValid() && expandedGroupId === targetGroupId && memberRequestGen === gen) {
				addMemberLoading = false;
			}
		}
	}

	async function handleRemoveMember(member: GroupMemberResponse) {
		if (!expandedGroupId) return;
		const guard = authService.createSessionGuard();
		const targetGroupId = expandedGroupId;
		const gen = memberRequestGen;
		try {
			await groupApi.removeMember(targetGroupId, member.userId);
			if (!guard.isValid()) return;
			const selectionValid = expandedGroupId === targetGroupId && memberRequestGen === gen;
			if (selectionValid) {
				members = members.filter((m) => m.id !== member.id);
			}
			catalogs.groups.update((groups) =>
				groups.map((g) =>
					g.id === targetGroupId ? { ...g, memberCount: Math.max(0, g.memberCount - 1) } : g
				)
			);
			if (selectionValid) {
				toast.success('Member removed');
			}
		} catch (err) {
			if (!guard.isValid()) return;
			if (expandedGroupId === targetGroupId && memberRequestGen === gen) {
				toast.error(err instanceof Error ? err.message : 'Failed to remove member');
			}
		}
	}

	/* --- Formatting --- */

	function formatDate(iso: string | null): string {
		if (!iso) return '\u2014';
		return new Date(iso).toLocaleDateString();
	}
</script>

<div class="groups-section">
	{#if loading && groups.length === 0}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={() => catalogs.groups.load()}>Retry</Button>
		</div>
	{:else}
		<div class="section-toolbar">
			<div class="toolbar-left">
				<span class="group-count">{groups.length} group{groups.length !== 1 ? 's' : ''}</span>
				<input
					type="search"
					class="search-input"
					bind:value={searchQuery}
					placeholder="Search groups…"
					aria-label="Search groups"
				/>
			</div>
			<Button variant="primary" size="sm" onclick={openCreate}>Create group</Button>
		</div>

		{#if filteredGroups.length === 0}
			<p class="empty-text">
				{searchQuery.trim() ? 'No groups match your search.' : 'No groups found.'}
			</p>
		{:else}
			<div class="group-table-wrapper">
				<table class="group-table">
					<thead>
						<tr>
							<th>Name</th>
							<th class="desc-col">Description</th>
							<th>Members</th>
							<th class="date-col">Created</th>
							<th class="actions-col">Actions</th>
						</tr>
					</thead>
					<tbody>
						{#each filteredGroups as group (group.id)}
							<tr>
								<td data-label="Group" class="name-cell">{group.name}</td>
								<td data-label="Description" class="desc-cell"
									><Description text={group.description || '—'} /></td
								>
								<td data-label="Members">
									<button
										type="button"
										class="member-count-btn"
										onclick={() => toggleMembers(group)}
										aria-expanded={expandedGroupId === group.id}
										aria-label="Toggle members for {group.name}"
									>
										{group.memberCount}
									</button>
								</td>
								<td data-label="Created" class="date-cell">{formatDate(group.createdAt)}</td>
								<td data-label="Actions" class="actions-cell">
									<RowActions edit={() => openEdit(group)}>
										<button
											type="button"
											class="action-link destructive"
											onclick={() => confirmDelete(group)}>Delete</button
										>
									</RowActions></td
								>
							</tr>

							{#if expandedGroupId === group.id}
								<tr>
									<td colspan="5" class="members-row">
										<div class="members-panel">
											<div class="members-header">
												<span class="members-label">Members</span>
												<div class="members-actions">
													<Button
														variant="secondary"
														size="sm"
														onclick={() => (addMemberOpen = true)}
													>
														Add member
													</Button>
													<button
														type="button"
														class="action-link"
														onclick={() => {
															expandedGroupId = null;
															members = [];
														}}>Close</button
													>
												</div>
											</div>

											{#if membersLoading}
												<div class="members-loading"><Spinner size="sm" /></div>
											{:else if members.length === 0}
												<p class="members-empty">No members in this group.</p>
											{:else}
												<table class="member-table">
													<thead>
														<tr>
															<th>User</th>
															<th class="date-col">Added</th>
															<th class="actions-col">Actions</th>
														</tr>
													</thead>
													<tbody>
														{#each members as member (member.id)}
															<tr>
																<td class="userid-cell" data-label="User"
																	>{member.displayName ?? 'Unavailable user'}</td
																>
																<td data-label="Added" class="date-cell"
																	>{formatDate(member.createdAt)}</td
																>
																<td class="actions-cell">
																	<button
																		type="button"
																		class="action-link destructive"
																		onclick={() => handleRemoveMember(member)}>Remove</button
																	>
																</td>
															</tr>
														{/each}
													</tbody>
												</table>
											{/if}
										</div>
									</td>
								</tr>
							{/if}
						{/each}
					</tbody>
				</table>
			</div>
		{/if}

		{#if showForm}
			<div
				class="form-overlay"
				role="dialog"
				aria-modal="true"
				aria-label={formTitle}
				tabindex="-1"
				use:modalOverlay={dismiss}
			>
				<div class="form-card">
					<h3 class="form-title">{formTitle}</h3>
					<form
						onsubmit={(e) => {
							e.preventDefault();
							handleSave();
						}}
						inert={saving}
						class="form-body"
						novalidate
					>
						<div class="form-row">
							<label class="form-label" for="g-name">Name</label>
							<input
								id="g-name"
								type="text"
								class="form-input"
								bind:value={formName}
								required
								placeholder="Group name"
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="g-desc">Description</label>
							<textarea
								id="g-desc"
								class="form-input form-textarea"
								bind:value={formDescription}
								placeholder="Optional description"
								rows="3"></textarea>
						</div>
						<div class="form-actions">
							<Button variant="secondary" size="sm" type="button" onclick={dismiss}>Cancel</Button>
							<Button
								variant="primary"
								size="sm"
								type="submit"
								disabled={!canSave}
								loading={saving}
							>
								{editingGroup ? 'Save changes' : 'Create'}
							</Button>
						</div>
					</form>
				</div>
			</div>
		{/if}
	{/if}
</div>

<ConfirmDialog
	open={deleteTargetId !== null}
	title="Delete group '{deleteTargetName}'?"
	message="Deleting this group will remove all members and permission grants. This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={handleDelete}
	oncancel={() => (deleteTargetId = null)}
/>

<AddMemberDialog
	directory
	open={addMemberOpen}
	isLoading={addMemberLoading}
	onclose={() => (addMemberOpen = false)}
	onadd={handleAddMember}
/>

<style>
	.groups-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-6) 0;
	}

	.error-state {
		text-align: center;
		padding: var(--space-4);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.section-toolbar {
		gap: var(--space-2);
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.toolbar-left {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.group-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
	}

	.search-input {
		padding: var(--space-1_5) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		width: 220px;
	}

	.search-input::placeholder {
		color: var(--color-text-disabled);
	}

	.search-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
	}

	/* --- Table --- */

	.group-table-wrapper {
		overflow-x: auto;
	}

	.group-table {
		width: 100%;
		border-collapse: collapse;
		font-size: var(--font-size-xs);
	}

	.group-table th {
		text-align: left;
		padding: var(--space-2) var(--space-2_5);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		border-bottom: 1px solid var(--color-border-subtle);
		white-space: nowrap;
	}

	.group-table td {
		padding: var(--space-2_5) var(--space-2_5);
		border-bottom: 1px solid var(--color-border-subtle);
		vertical-align: middle;
	}

	.group-table tbody tr:hover {
		background: var(--color-state-hover-bg);
	}

	.name-cell {
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.desc-cell {
		color: var(--color-text-secondary);
		overflow-wrap: anywhere;
	}

	.date-cell {
		white-space: nowrap;
		color: var(--color-text-tertiary);
	}

	.actions-col {
		text-align: right;
	}

	.actions-cell {
		text-align: right;
	}

	.action-link {
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		cursor: pointer;
		padding: 0;
		white-space: nowrap;
	}

	.action-link:hover {
		text-decoration: underline;
	}

	.action-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.action-link.destructive {
		color: var(--color-interactive-destructive);
	}

	/* --- Member count button --- */

	.member-count-btn {
		border: none;
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		cursor: pointer;
		line-height: 1;
		min-width: 28px;
		text-align: center;
	}

	.member-count-btn:hover {
		background: var(--color-accent);
		color: var(--color-surface);
	}

	.member-count-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	/* --- Members inline row --- */

	.members-row {
		background: var(--color-surface-sunken);
		padding: var(--space-3) !important;
	}

	.members-panel {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.members-header {
		display: flex;
		justify-content: space-between;
		align-items: center;
	}

	.members-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.members-actions {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.members-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-3) 0;
	}

	.members-empty {
		margin: 0;
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		font-style: italic;
	}

	/* --- Members sub-table --- */

	.member-table {
		width: 100%;
		border-collapse: collapse;
		font-size: var(--font-size-xs);
	}

	.member-table th {
		text-align: left;
		padding: var(--space-1_5) var(--space-2_5);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		border-bottom: 1px solid var(--color-border-subtle);
		white-space: nowrap;
	}

	.member-table td {
		padding: var(--space-2) var(--space-2_5);
		border-bottom: 1px solid var(--color-border-subtle);
		vertical-align: middle;
	}

	.member-table tbody tr:hover {
		background: var(--color-state-hover-bg);
	}

	.userid-cell {
		font-family: var(--font-mono, monospace);
		font-size: var(--font-size-xs);
		color: var(--color-text-primary);
		word-break: break-all;
	}

	/* --- Form overlay --- */

	.form-overlay {
		position: fixed;
		inset: 0;
		z-index: var(--z-modal);
		display: flex;
		align-items: center;
		justify-content: center;
		background: var(--color-overlay);
		padding: var(--space-4);
	}

	.form-card {
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		padding: var(--space-5);
		width: 100%;
		max-width: 440px;
		max-height: 85vh;
		overflow-y: auto;
		box-shadow: var(--shadow-lg);
	}

	.form-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0 0 var(--space-4);
	}

	.form-body {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.form-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.form-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.form-input {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.form-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-textarea {
		resize: vertical;
		min-height: 60px;
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}

	.member-table .actions-col {
		width: 5rem;
	}
	.members-header,
	.members-actions {
		flex-wrap: wrap;
		gap: var(--space-2);
	}
	@container (max-width:26rem) {
		.member-table,
		.member-table tbody {
			display: block;
		}
		.member-table thead {
			position: absolute;
			clip-path: inset(50%);
			width: 1px;
			height: 1px;
		}
		.member-table tbody tr {
			display: grid;
			grid-template-columns: minmax(0, 1fr) auto;
			align-items: center;
			padding-block: var(--space-2);
			border-bottom: 1px solid var(--color-border);
		}
		.member-table tbody td {
			padding: var(--space-1);
			border: 0;
		}
		.member-table .actions-cell {
			grid-column: 2;
			grid-row: 1/3;
		}
		.member-table .date-cell::before {
			content: attr(data-label) ' ';
		}
	}
</style>
