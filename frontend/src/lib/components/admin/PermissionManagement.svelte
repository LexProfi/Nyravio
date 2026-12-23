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
	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { groupApi } from '#lib/admin/groupApi.ts';
	import type {
		PermissionGrantResponse,
		GranteeType,
		GrantType,
		Permission,
		EffectivePermissionsResponse
	} from '#lib/admin/groupTypes.ts';
	import { ALL_PERMISSIONS, PERMISSION_LABELS } from '#lib/admin/groupTypes.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	let { catalogs }: { catalogs: AdminCatalogs } = $props();

	/* --- State --- */

	let granteeType = $state<GranteeType>('USER');
	let granteeId = $state('');

	const groups = $derived(catalogs.groups.items);
	const groupsLoading = $derived(catalogs.groups.loading);
	let grants = $state<PermissionGrantResponse[]>([]);
	let grantsLoaded = $state(false);
	let loading = $state(false);
	let error = $state('');

	let effectivePerms = $state<EffectivePermissionsResponse | null>(null);
	let effectiveLoading = $state(false);

	let newPermission = $state<Permission>(ALL_PERMISSIONS[0]);
	let newGrantType = $state<GrantType>('GRANT');
	let granting = $state(false);

	let revokeTargetId = $state<string | null>(null);
	let revokeTargetLabel = $state('');
	let grantRequestGen = 0;

	const canLoad = $derived(granteeId.trim().length > 0);

	/* --- Lifecycle --- */

	onMount(() => {
		void catalogs.groups.ensure();
	});

	function clearGrants() {
		grantRequestGen++;
		grantsLoaded = false;
		grants = [];
		effectivePerms = null;
		loading = false;
		effectiveLoading = false;
		granting = false;
		error = '';
		revokeTargetId = null;
		revokeTargetLabel = '';
		newPermission = ALL_PERMISSIONS[0];
		newGrantType = 'GRANT';
	}
	function selectTarget(id: string) {
		if (granteeId !== id) {
			clearGrants();
			granteeId = id;
		}
	}

	// A manually entered ID need not be in the quick selector. Only clear a known removal.
	let previousGroups: typeof groups = [];
	$effect(() => {
		const id = granteeId.trim();

		if (
			granteeType === 'GROUP' &&
			previousGroups.some((g) => g.id === id) &&
			!groups.some((g) => g.id === id)
		)
			selectTarget('');
		previousGroups = groups;
	});

	async function loadGrants() {
		if (!canLoad) return;
		const guard = authService.createSessionGuard();
		const targetType = granteeType;
		const targetId = granteeId.trim();
		const gen = ++grantRequestGen;
		loading = true;
		error = '';
		grantsLoaded = false;
		effectivePerms = null;
		try {
			const result = await groupApi.listGrants(targetType, targetId);
			if (!guard.isValid()) return;
			if (grantRequestGen !== gen) return;
			grants = result;
			grantsLoaded = true;
			if (targetType === 'USER') {
				await loadEffectivePermsFor(targetId, gen, guard);
			}
		} catch (err) {
			if (!guard.isValid()) return;
			if (grantRequestGen !== gen) return;
			error = err instanceof Error ? err.message : 'Failed to load grants';
		} finally {
			if (guard.isValid() && grantRequestGen === gen) {
				loading = false;
			}
		}
	}

	async function loadEffectivePermsFor(
		targetUserId: string,
		gen: number,
		guard: ReturnType<typeof authService.createSessionGuard>
	) {
		effectiveLoading = true;
		try {
			const result = await groupApi.getEffectivePerms(targetUserId);
			if (!guard.isValid() || grantRequestGen !== gen) return;
			if (granteeId.trim() !== targetUserId || granteeType !== 'USER') return;
			effectivePerms = result;
		} catch {
			if (!guard.isValid() || grantRequestGen !== gen) return;
			if (granteeId.trim() === targetUserId && granteeType === 'USER') {
				effectivePerms = null;
			}
		} finally {
			if (guard.isValid() && grantRequestGen === gen && granteeId.trim() === targetUserId) {
				effectiveLoading = false;
			}
		}
	}

	/* --- Grant creation --- */

	async function handleCreateGrant() {
		if (granting) return;
		const guard = authService.createSessionGuard();
		const targetType = granteeType;
		const targetId = granteeId.trim();
		const gen = grantRequestGen;
		granting = true;
		try {
			await groupApi.createGrant({
				granteeType: targetType,
				granteeId: targetId,
				permission: newPermission,
				grantType: newGrantType
			});
			if (!guard.isValid()) return;
			const selectionValid =
				granteeType === targetType && granteeId.trim() === targetId && grantRequestGen === gen;
			if (selectionValid) {
				granting = false;
				toast.success('Permission grant created');
				await loadGrants();
			}
		} catch (err) {
			if (!guard.isValid()) return;
			if (granteeType === targetType && granteeId.trim() === targetId && grantRequestGen === gen) {
				toast.error(err instanceof Error ? err.message : 'Failed to create grant');
			}
		} finally {
			if (guard.isValid() && grantRequestGen === gen) {
				granting = false;
			}
		}
	}

	/* --- Grant revocation --- */

	function confirmRevoke(grant: PermissionGrantResponse) {
		revokeTargetId = grant.id;
		revokeTargetLabel = `${PERMISSION_LABELS[grant.permission]} (${grant.grantType})`;
	}

	async function handleRevoke() {
		if (!revokeTargetId) return;
		const guard = authService.createSessionGuard();
		const id = revokeTargetId;
		const targetType = granteeType;
		const targetUserId = granteeId.trim();
		const gen = grantRequestGen;
		revokeTargetId = null;
		try {
			await groupApi.revokeGrant(id);
			if (!guard.isValid()) return;
			const selectionValid =
				granteeType === targetType && granteeId.trim() === targetUserId && grantRequestGen === gen;
			if (selectionValid) {
				grants = grants.filter((g) => g.id !== id);
				toast.success('Grant revoked');
				if (targetType === 'USER') {
					await loadEffectivePermsFor(targetUserId, gen, guard);
				}
			}
		} catch (err) {
			if (!guard.isValid()) return;
			if (
				granteeType === targetType &&
				granteeId.trim() === targetUserId &&
				grantRequestGen === gen
			) {
				toast.error(err instanceof Error ? err.message : 'Failed to revoke grant');
			}
		}
	}

	/* --- Grantee type toggle --- */

	function setGranteeType(type: GranteeType) {
		if (type === granteeType) return;
		granteeType = type;
		granteeId = '';
		clearGrants();
	}

	/* --- Formatting --- */

	function formatDate(iso: string | null | undefined): string {
		if (!iso) return '\u2014';
		const d = new Date(iso);
		return d.toLocaleDateString(undefined, {
			year: 'numeric',
			month: 'short',
			day: 'numeric'
		});
	}
</script>

<div class="permissions-section">
	<!-- Grantee selector -->
	<div class="selector-panel">
		<div class="selector-row">
			<span class="selector-label">Grantee type</span>
			<div class="toggle-group" role="radiogroup" aria-label="Grantee type">
				<button
					type="button"
					class="toggle-btn"
					class:toggle-active={granteeType === 'USER'}
					role="radio"
					aria-checked={granteeType === 'USER'}
					onclick={() => setGranteeType('USER')}
				>
					User
				</button>
				<button
					type="button"
					class="toggle-btn"
					class:toggle-active={granteeType === 'GROUP'}
					role="radio"
					aria-checked={granteeType === 'GROUP'}
					onclick={() => setGranteeType('GROUP')}
				>
					Group
				</button>
			</div>
		</div>

		<div class="selector-row">
			<label class="selector-label" for="perm-grantee-id">
				{granteeType === 'USER' ? 'User ID' : 'Group ID'}
			</label>
			<div class="id-input-group">
				<input
					id="perm-grantee-id"
					type="text"
					class="form-input"
					value={granteeId}
					oninput={(e) => selectTarget(e.currentTarget.value)}
					placeholder={granteeType === 'USER'
						? 'Enter user ID\u2026'
						: 'Enter group ID or select below\u2026'}
					onkeydown={(e) => {
						if (e.key === 'Enter' && canLoad) loadGrants();
					}}
				/>
				<Button variant="primary" size="sm" disabled={!canLoad} {loading} onclick={loadGrants}>
					Load
				</Button>
			</div>
		</div>

		{#if granteeType === 'GROUP'}
			<div class="selector-row">
				<label class="selector-label" for="perm-group-select">Quick-select group</label>
				{#if catalogs.groups.error}
					<span role="alert">{catalogs.groups.error}</span><Button
						variant="secondary"
						size="sm"
						onclick={() => catalogs.groups.load()}>Retry</Button
					>
				{:else if groupsLoading}
					<Spinner size="sm" />
				{:else if groups.length > 0}
					<select
						id="perm-group-select"
						class="form-input"
						value={granteeId}
						onchange={(e) => selectTarget(e.currentTarget.value)}
					>
						<option value="">Choose a group\u2026</option>
						{#each groups as group (group.id)}
							<option value={group.id}>{group.name} ({group.id})</option>
						{/each}
					</select>
				{:else}
					<span class="hint-text">No groups available.</span>
				{/if}
			</div>
		{/if}
	</div>

	<!-- Loading / Error states -->
	{#if loading && !grantsLoaded}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={loadGrants}>Retry</Button>
		</div>
	{:else if grantsLoaded}
		<!-- Grants table -->
		<div class="subsection">
			<h3 class="subsection-title">
				Current grants
				<span class="grant-count">{grants.length}</span>
			</h3>

			{#if grants.length === 0}
				<p class="empty-text">
					No permission grants for this {granteeType === 'USER' ? 'user' : 'group'}.
				</p>
			{:else}
				<div class="table-wrapper">
					<table class="grants-table">
						<thead>
							<tr>
								<th>Permission</th>
								<th>Type</th>
								<th>Created</th>
								<th class="actions-col">Actions</th>
							</tr>
						</thead>
						<tbody>
							{#each grants as grant (grant.id)}
								<tr>
									<td class="permission-cell">
										{PERMISSION_LABELS[grant.permission] ?? grant.permission}
									</td>
									<td>
										<span
											class="type-badge"
											class:type-grant={grant.grantType === 'GRANT'}
											class:type-deny={grant.grantType === 'DENY'}
										>
											{grant.grantType}
										</span>
									</td>
									<td class="date-cell">{formatDate(grant.createdAt)}</td>
									<td class="actions-cell">
										<button
											type="button"
											class="action-link destructive"
											onclick={() => confirmRevoke(grant)}
										>
											Revoke
										</button>
									</td>
								</tr>
							{/each}
						</tbody>
					</table>
				</div>
			{/if}
		</div>

		<!-- Add grant section -->
		<div class="subsection">
			<h3 class="subsection-title">Add grant</h3>
			<form
				class="add-grant-form"
				onsubmit={(e) => {
					e.preventDefault();
					handleCreateGrant();
				}}
				novalidate
			>
				<div class="form-row">
					<label class="form-label" for="perm-new-permission">Permission</label>
					<select id="perm-new-permission" class="form-input" bind:value={newPermission}>
						{#each ALL_PERMISSIONS as perm (perm)}
							<option value={perm}>{PERMISSION_LABELS[perm] ?? perm}</option>
						{/each}
					</select>
				</div>

				<div class="form-row">
					<span class="form-label">Grant type</span>
					<div class="toggle-group" role="radiogroup" aria-label="Grant type">
						<button
							type="button"
							class="toggle-btn"
							class:toggle-active={newGrantType === 'GRANT'}
							role="radio"
							aria-checked={newGrantType === 'GRANT'}
							onclick={() => (newGrantType = 'GRANT')}
						>
							Grant
						</button>
						<button
							type="button"
							class="toggle-btn"
							class:toggle-active={newGrantType === 'DENY'}
							class:toggle-disabled={granteeType === 'GROUP'}
							role="radio"
							aria-checked={newGrantType === 'DENY'}
							disabled={granteeType === 'GROUP'}
							onclick={() => (newGrantType = 'DENY')}
						>
							Deny
						</button>
					</div>
					{#if granteeType === 'GROUP'}
						<span class="hint-text">DENY is not available for groups (additive only).</span>
					{/if}
				</div>

				<div class="form-actions">
					<Button variant="primary" size="sm" type="submit" loading={granting}>Grant</Button>
				</div>
			</form>
		</div>

		<!-- Effective permissions (users only) -->
		{#if granteeType === 'USER'}
			<div class="subsection">
				<h3 class="subsection-title">Effective permissions</h3>
				{#if effectiveLoading}
					<div class="loading-state"><Spinner size="sm" /></div>
				{:else if effectivePerms && effectivePerms.permissions && effectivePerms.permissions.length > 0}
					<div class="effective-pills">
						{#each effectivePerms.permissions as perm (perm)}
							<span class="perm-pill">{PERMISSION_LABELS[perm] ?? perm}</span>
						{/each}
					</div>
				{:else}
					<p class="empty-text">No effective permissions resolved for this user.</p>
				{/if}
			</div>
		{/if}
	{/if}
</div>

<ConfirmDialog
	open={revokeTargetId !== null}
	title="Revoke grant"
	message="Are you sure you want to revoke the grant: {revokeTargetLabel}? This change takes effect immediately."
	confirmLabel="Revoke"
	variant="destructive"
	onconfirm={handleRevoke}
	oncancel={() => (revokeTargetId = null)}
/>

<style>
	.permissions-section {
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

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
	}

	/* --- Selector panel --- */

	.selector-panel {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		padding: var(--space-4);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-lg);
		border: 1px solid var(--color-border-subtle);
	}

	.selector-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.selector-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.id-input-group {
		display: flex;
		gap: var(--space-2);
		align-items: center;
	}

	.id-input-group .form-input {
		flex: 1;
	}

	/* --- Toggle group (radio-style buttons) --- */

	.toggle-group {
		display: inline-flex;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		overflow: hidden;
	}

	.toggle-btn {
		border: none;
		background: var(--color-surface-elevated);
		color: var(--color-text-secondary);
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		padding: var(--space-1_5) var(--space-3);
		cursor: pointer;
		transition:
			background 0.1s,
			color 0.1s;
	}

	.toggle-btn:not(:last-child) {
		border-right: 1px solid var(--color-border-default);
	}

	.toggle-btn:hover:not(.toggle-active):not(:disabled) {
		background: var(--color-state-hover-bg);
	}

	.toggle-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.toggle-active {
		background: var(--color-accent);
		color: var(--color-accent-text);
	}

	.toggle-disabled {
		opacity: 0.4;
		cursor: not-allowed;
	}

	/* --- Subsection headers --- */

	.subsection {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.subsection-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.grant-count {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		min-width: 20px;
		height: 20px;
		padding: 0 var(--space-1);
		border-radius: var(--radius-full);
		background: var(--color-surface-sunken);
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
	}

	/* --- Grants table --- */

	.table-wrapper {
		overflow-x: auto;
	}

	.grants-table {
		width: 100%;
		border-collapse: collapse;
		font-size: var(--font-size-xs);
	}

	.grants-table th {
		text-align: left;
		padding: var(--space-2) var(--space-2_5);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		border-bottom: 1px solid var(--color-border-subtle);
		white-space: nowrap;
	}

	.grants-table td {
		padding: var(--space-2_5) var(--space-2_5);
		border-bottom: 1px solid var(--color-border-subtle);
		vertical-align: middle;
	}

	.grants-table tbody tr:hover {
		background: var(--color-state-hover-bg);
	}

	.permission-cell {
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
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

	/* --- Type badges (GRANT/DENY) --- */

	.type-badge {
		display: inline-block;
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		line-height: 1;
		white-space: nowrap;
	}

	.type-grant {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
	}

	.type-deny {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
	}

	/* --- Action links --- */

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

	/* --- Add grant form --- */

	.add-grant-form {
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

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}

	.hint-text {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-style: italic;
	}

	/* --- Effective permissions pills --- */

	.effective-pills {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2);
	}

	.perm-pill {
		display: inline-block;
		padding: var(--space-1) var(--space-2_5);
		border-radius: var(--radius-full);
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		line-height: 1;
		white-space: nowrap;
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
	}
</style>
