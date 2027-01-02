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
	import RowActions from './RowActions.svelte';
	import { registerDraft } from '#lib/admin/drafts.ts';
	let baseline = $state('');
	function snapshot() {
		return JSON.stringify([formDisplayName, formRole, email, password]);
	}
	const protect = registerDraft(
		() => showForm && baseline !== snapshot(),
		handleSave,
		() => saving
	);
	function dismiss() {
		void protect(closeForm);
	}

	import { modalOverlay } from '#lib/components/modal-focus.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type {
		UserAdminResponse,
		UserAdminPage,
		UpdateUserAdminRequest,
		UserRole,
		AdminCustomInstructionsResponse
	} from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	const ROLE_LABELS: Record<UserRole, string> = {
		USER: 'User',
		ADMIN: 'Admin',
		SYSTEM_ADMIN: 'System Admin'
	};

	const PAGE_SIZE = 50;

	let page = $state<UserAdminPage | null>(null);
	let loading = $state(true);
	let error = $state('');
	let currentPage = $state(0);

	let searchQuery = $state('');

	const filteredUsers = $derived(page?.content ?? []);
	let sequence = 0;
	let showForm = $state(false);
	let email = $state(''),
		password = $state('');
	const system = $derived(authService.user?.role === 'SYSTEM_ADMIN');
	let editingUser = $state<UserAdminResponse | null>(null);
	let formDisplayName = $state('');
	let formRole = $state<UserRole>('USER');
	let saving = $state(false);

	let disableTargetId = $state<string | null>(null);
	let disableTargetName = $state('');

	let instructionsUserId = $state<string | null>(null);
	let instructionsResult = $state<AdminCustomInstructionsResponse | null>(null);
	let instructionsLoading = $state(false);

	const canSave = $derived(formDisplayName.trim().length > 0);

	$effect(() => {
		const query = searchQuery.trim();
		closeInstructions();
		const revision = ++sequence;
		const timer = setTimeout(() => void loadUsers(0, query, revision), query ? 250 : 0);
		return () => {
			clearTimeout(timer);
			sequence++;
			instructionRequest++;
		};
	});

	async function loadUsers(pageNum: number, query = searchQuery.trim(), revision = ++sequence) {
		closeInstructions();
		loading = true;
		error = '';
		try {
			const result = await adminApi.listUsers({ page: pageNum, size: PAGE_SIZE, query });
			if (sequence !== revision) return;
			page = result;
			currentPage = pageNum;
		} catch (err) {
			if (sequence === revision)
				error = err instanceof Error ? err.message : 'Failed to load users';
		} finally {
			if (sequence === revision) loading = false;
		}
	}

	function openEdit(user: UserAdminResponse) {
		editingUser = user;
		formDisplayName = user.displayName;
		formRole = user.role;
		baseline = snapshot();
		showForm = true;
	}

	function closeForm() {
		password = '';
		email = '';
		baseline = '';
		showForm = false;
		editingUser = null;
	}

	async function handleSave() {
		if (!canSave || saving) return;
		saving = true;
		try {
			if (!editingUser) {
				await adminApi.createUser({
					email: email.trim(),
					password,
					displayName: formDisplayName.trim(),
					role: formRole
				});
				closeForm();
				searchQuery = '';
				await loadUsers(0);
				toast.success('Account created');
				return;
			}
			const req: UpdateUserAdminRequest = {};
			if (formDisplayName.trim() !== editingUser.displayName) {
				req.displayName = formDisplayName.trim();
			}
			if (formRole !== editingUser.role) {
				req.role = formRole;
			}
			const updated = await adminApi.updateUser(editingUser.id, req);
			if (page) {
				page = {
					...page,
					content: page.content.map((u) => (u.id === updated.id ? updated : u))
				};
			}
			toast.success('User updated');
			closeForm();
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update user');
		} finally {
			saving = false;
		}
	}

	function confirmDisable(user: UserAdminResponse) {
		disableTargetId = user.id;
		disableTargetName = `${user.displayName} (${user.email})`;
	}

	async function handleDisable() {
		if (!disableTargetId) return;
		const id = disableTargetId;
		disableTargetId = null;
		try {
			await adminApi.disableUser(id);
			if (page) {
				page = {
					...page,
					content: page.content.map((u) => (u.id === id ? { ...u, enabled: false } : u))
				};
			}
			toast.success('User disabled');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to disable user');
		}
	}

	async function handleEnable(user: UserAdminResponse) {
		try {
			await adminApi.enableUser(user.id);
			if (page) {
				page = {
					...page,
					content: page.content.map((u) => (u.id === user.id ? { ...u, enabled: true } : u))
				};
			}
			toast.success('User enabled');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to enable user');
		}
	}

	async function handleUnlock(user: UserAdminResponse) {
		try {
			await adminApi.unlockUser(user.id);
			if (page) {
				page = {
					...page,
					content: page.content.map((u) =>
						u.id === user.id ? { ...u, locked: false, lockedUntil: null } : u
					)
				};
			}
			toast.success('User unlocked');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to unlock user');
		}
	}

	import { HttpError } from '#lib/api/types.ts';
	let instructionsError = $state('');
	let instructionRequest = 0;
	function closeInstructions() {
		instructionRequest++;
		instructionsUserId = null;
		instructionsResult = null;
		instructionsLoading = false;
		instructionsError = '';
	}
	async function handleViewInstructions(user: UserAdminResponse) {
		closeInstructions();
		const session = authService.createSessionGuard();
		const request = instructionRequest;
		const current = () => request === instructionRequest && session.isValid();
		instructionsUserId = user.id;
		instructionsLoading = true;
		try {
			const result = await adminApi.getUserCustomInstructions(user.id);
			if (result.userId !== user.id) throw new Error();
			if (current()) instructionsResult = result;
		} catch (err) {
			if (current())
				instructionsError =
					err instanceof HttpError && err.status === 404
						? 'Instructions not found or user unavailable.'
						: 'Could not load instructions.';
		} finally {
			if (current()) instructionsLoading = false;
		}
	}

	function formatDate(iso: string | null): string {
		if (!iso) return '—';
		const d = new Date(iso);
		return d.toLocaleDateString(undefined, {
			year: 'numeric',
			month: 'short',
			day: 'numeric'
		});
	}

	function formatDateTime(iso: string | null): string {
		if (!iso) return '—';
		const d = new Date(iso);
		return d.toLocaleString(undefined, {
			year: 'numeric',
			month: 'short',
			day: 'numeric',
			hour: '2-digit',
			minute: '2-digit'
		});
	}
</script>

<div class="users-section">
	{#if loading && !page}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={() => loadUsers(currentPage)}>Retry</Button>
		</div>
	{:else if page}
		<div class="section-toolbar">
			<div class="toolbar-left">
				<span class="user-count"
					>{page.totalElements} user{page.totalElements !== 1 ? 's' : ''}</span
				>
				<input
					type="search"
					class="search-input"
					bind:value={searchQuery}
					placeholder="Search name or email…"
					aria-label="Search users"
				/>
			</div>
			<Button
				size="sm"
				onclick={() => {
					formRole = 'USER';
					formDisplayName = '';
					baseline = snapshot();
					showForm = true;
				}}>Create user</Button
			>
		</div>

		{#if filteredUsers.length === 0}
			<p class="empty-text">
				{searchQuery.trim() ? 'No users match your search.' : 'No users found.'}
			</p>
		{:else}
			<div class="user-table-wrapper">
				<table class="user-table">
					<thead>
						<tr>
							<th>User</th>
							<th>Role</th>
							<th>Status</th>
							<th>MFA</th>
							<th>Last active</th>
							<th class="actions-col">Actions</th>
						</tr>
					</thead>
					<tbody>
						{#each filteredUsers as user (user.id)}
							<tr>
								<td data-label="User" class="user-cell">
									<div class="identity">
										<span class="avatar" aria-hidden="true"
											>{Array.from(user.displayName.trim() || user.email)[0]?.toUpperCase()}</span
										>
										<div>
											<span class="user-name">{user.displayName}</span>
											<span class="user-email">{user.email}</span>
										</div>
									</div>
								</td>
								<td data-label="Role">
									<span class="role-badge" class:privileged={user.role !== 'USER'}
										>{ROLE_LABELS[user.role]}</span
									>
								</td>
								<td data-label="Status">
									{#if !user.enabled}
										<span class="status-badge status-disabled">Disabled</span>
									{:else if user.locked}
										<span class="status-badge status-locked">Locked</span>
									{:else}
										<span class="status-badge status-active">Active</span>
									{/if}
								</td>
								<td data-label="MFA">
									<span class="mfa-indicator" class:mfa-on={user.mfaEnabled}>
										{user.mfaEnabled ? 'On' : 'Off'}
									</span>
								</td>
								<td data-label="Last active" class="date-cell">
									<span>{formatDateTime(user.lastActive)}</span>
									<span class="created">Created {formatDate(user.createdAt)}</span>
								</td>
								<td data-label="Actions" class="actions-cell">
									<RowActions edit={() => openEdit(user)}>
										{#if user.locked}
											<button type="button" class="action-link" onclick={() => handleUnlock(user)}
												>Unlock</button
											>
										{/if}
										<button
											type="button"
											class="action-link"
											onclick={() => handleViewInstructions(user)}>Instructions</button
										>
										{#if user.id !== authService.user?.id}{#if user.enabled}
												<button
													type="button"
													class="action-link destructive"
													onclick={() => confirmDisable(user)}>Disable</button
												>
											{:else}
												<button type="button" class="action-link" onclick={() => handleEnable(user)}
													>Enable</button
												>
											{/if}
										{/if}</RowActions
									></td
								>
							</tr>
							{#if instructionsUserId === user.id}
								<tr>
									<td colspan="6" class="instructions-row">
										{#if instructionsLoading}
											<Spinner size="sm" />
										{:else if instructionsError}<span role="alert">{instructionsError}</span>
											<button type="button" class="action-link" onclick={closeInstructions}
												>Close</button
											>{:else if instructionsResult}
											<div class="instructions-panel">
												<div class="instructions-header">
													<span class="instructions-label">Custom instructions</span>
													<button type="button" class="action-link" onclick={closeInstructions}
														>Close</button
													>
												</div>
												{#if instructionsResult.customInstructions}
													<pre
														class="instructions-text">{instructionsResult.customInstructions}</pre>
												{:else}
													<p class="instructions-empty">No custom instructions set.</p>
												{/if}
											</div>
										{/if}
									</td>
								</tr>
							{/if}
						{/each}
					</tbody>
				</table>
			</div>

			{#if page.totalPages > 1}
				<div class="pagination">
					<Button
						variant="secondary"
						size="sm"
						disabled={currentPage === 0}
						onclick={() => loadUsers(currentPage - 1)}
					>
						Previous
					</Button>
					<span class="page-info">Page {currentPage + 1} of {page.totalPages}</span>
					<Button
						variant="secondary"
						size="sm"
						disabled={currentPage >= page.totalPages - 1}
						onclick={() => loadUsers(currentPage + 1)}
					>
						Next
					</Button>
				</div>
			{/if}
		{/if}

		{#if showForm}
			<div
				class="form-overlay"
				role="dialog"
				aria-modal="true"
				aria-label={editingUser ? 'Edit user' : 'Create user'}
				tabindex="-1"
				use:modalOverlay={dismiss}
			>
				<div class="form-card">
					<h3 class="form-title">{editingUser ? 'Edit user' : 'Create local user'}</h3>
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
							{#if editingUser}<span class="form-label">Email</span>
								<span class="form-value">{editingUser.email}</span>{:else}
								<label class="form-label" for="u-email">Email</label><input
									class="form-input"
									id="u-email"
									type="email"
									bind:value={email}
									required
									autocomplete="off"
								/>
								<label class="form-label" for="u-password">Initial password</label><input
									class="form-input"
									id="u-password"
									type="password"
									autocomplete="new-password"
									required
									bind:value={password}
								/>
								<p class="form-hint">
									Share the password privately. Ask the user to change it after signing in.
								</p>{/if}
						</div>
						<div class="form-row">
							<label class="form-label" for="u-name">Display name</label>
							<input
								id="u-name"
								type="text"
								class="form-input"
								bind:value={formDisplayName}
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="u-role">Role</label>
							<select
								id="u-role"
								disabled={!system || editingUser?.id === authService.user?.id}
								class="form-input"
								bind:value={formRole}
							>
								<option value="USER">User</option>
								<option value="ADMIN">Admin</option>
								{#if editingUser}<option value="SYSTEM_ADMIN">System Admin</option>{/if}
							</select>
							{#if editingUser && formRole !== editingUser.role}
								<span class="form-hint-warning"
									>Changing role will revoke all active sessions for this user.</span
								>
							{/if}
						</div>
						{#if editingUser}<div class="form-row">
								<span class="form-label">Status</span>
								<span class="form-value">
									{editingUser.enabled ? 'Active' : 'Disabled'}
									{#if editingUser.locked}
										&middot; Locked until {formatDateTime(editingUser.lockedUntil)}
									{/if}
								</span>
							</div>
							<div class="form-row">
								<span class="form-label">MFA</span>
								<span class="form-value">{editingUser.mfaEnabled ? 'Enabled' : 'Not enrolled'}</span
								>
							</div>
							<div class="form-row">
								<span class="form-label">Created</span>
								<span class="form-value">{formatDateTime(editingUser.createdAt)}</span>
							</div>{/if}
						<div class="form-actions">
							<Button variant="secondary" size="sm" type="button" onclick={dismiss}>Cancel</Button>
							<Button
								variant="primary"
								size="sm"
								type="submit"
								disabled={!canSave || (!editingUser && (!password || !email.trim()))}
								loading={saving}
							>
								{editingUser ? 'Save changes' : 'Create account'}
							</Button>
						</div>
					</form>
				</div>
			</div>
		{/if}
	{/if}
</div>

<ConfirmDialog
	open={disableTargetId !== null}
	title="Disable user"
	message="Are you sure you want to disable {disableTargetName}? All active sessions will be revoked."
	confirmLabel="Disable"
	variant="destructive"
	onconfirm={handleDisable}
	oncancel={() => (disableTargetId = null)}
/>

<style>
	.users-section {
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
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.toolbar-left {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.user-count {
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

	.user-table-wrapper {
		overflow-x: auto;
	}

	.user-table {
		width: 100%;
		border-collapse: collapse;
		font-size: var(--font-size-xs);
	}

	.user-table th {
		text-align: left;
		padding: var(--space-2) var(--space-2_5);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		border-bottom: 1px solid var(--color-border-subtle);
		white-space: nowrap;
	}

	.user-table td {
		padding: var(--space-2_5) var(--space-2_5);
		border-bottom: 1px solid var(--color-border-subtle);
		vertical-align: middle;
	}

	.user-table tbody tr:hover {
		background: var(--color-state-hover-bg);
	}

	.identity {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}
	.avatar {
		flex: none;
		display: grid;
		place-items: center;
		width: 2rem;
		height: 2rem;
		border-radius: var(--radius-full);
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent-emphasis);
		font-weight: var(--font-weight-semibold);
	}
	.identity div {
		min-width: 0;
	}
	.user-name,
	.user-email,
	.created {
		display: block;
	}
	.user-name {
		font-weight: var(--font-weight-medium);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}
	.user-email,
	.created {
		color: var(--color-text-secondary);
		margin-top: var(--space-0_5);
	}
	.role-badge {
		color: var(--color-text-secondary);
	}
	.privileged {
		color: var(--color-accent-emphasis);
		font-weight: var(--font-weight-semibold);
	}
	.status-badge {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1_5);
	}
	.status-badge::before {
		content: '';
		width: 0.4rem;
		height: 0.4rem;
		flex: none;
		border-radius: 50%;
		background: currentColor;
	}
	.status-active,
	.mfa-on {
		color: var(--color-feedback-success-fg);
	}
	.status-disabled,
	.mfa-indicator:not(.mfa-on) {
		color: var(--color-text-secondary);
	}
	.status-locked {
		color: var(--color-feedback-error-fg);
	}
	.date-cell {
		font-variant-numeric: tabular-nums;
	}
	.user-table .actions-col,
	.actions-cell {
		text-align: right;
	}
	.user-table th:first-child {
		width: 30%;
	}
	.user-table th:nth-child(2) {
		width: 14%;
	}
	.user-table th:nth-child(3) {
		width: 13%;
	}
	.user-table th:nth-child(4) {
		width: 8%;
	}
	.user-table .actions-col {
		width: 6rem;
	}
	@media (pointer: coarse) {
		.user-table .actions-col {
			width: 7.5rem;
		}
	}
	@container (max-width:45rem) {
		.user-table thead {
			clip-path: inset(50%);
			overflow: hidden;
			width: 1px;
			height: 1px;
			position: absolute;
		}
		.user-table,
		.user-table tbody {
			display: block;
		}
		.user-table tbody tr {
			display: grid;
			grid-template-columns: auto auto 1fr auto;
			align-items: center;
			gap: var(--space-2) var(--space-3);
			padding: var(--space-3) var(--space-1);
			border-bottom: 1px solid var(--color-border-subtle);
		}
		.user-table tbody td {
			padding: 0;
			border: 0;
		}
		.user-cell {
			grid-column: 1/4;
		}
		.actions-cell {
			grid-row: 1;
			grid-column: 4;
		}
		.date-cell,
		td[colspan] {
			grid-column: 1/-1;
		}
		.date-cell {
			display: flex;
			flex-wrap: wrap;
			gap: var(--space-1);
			color: var(--color-text-secondary);
		}
		.created {
			margin: 0 0 0 auto;
		}
		td[data-label='MFA'] {
			grid-column: 3/-1;
		}
		.date-cell::before,
		td[data-label='MFA']::before {
			content: attr(data-label) ' ';
			color: var(--color-text-secondary);
		}
	}
	@container (max-width:28rem) {
		.avatar {
			display: none;
		}
		.created {
			flex-basis: 100%;
		}
		.user-table tbody tr {
			column-gap: var(--space-2);
		}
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

	/* --- Instructions inline row --- */

	.instructions-row {
		background: var(--color-surface-sunken);
		padding: var(--space-3) !important;
	}

	.instructions-panel {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.instructions-header {
		display: flex;
		justify-content: space-between;
		align-items: center;
	}

	.instructions-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.instructions-text {
		margin: 0;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		word-break: break-word;
		line-height: var(--leading-relaxed);
		max-height: min(32dvh, 20rem);
		max-width: 76ch;
		overflow-y: auto;
	}

	.instructions-empty {
		margin: 0;
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		font-style: italic;
	}

	/* --- Pagination --- */

	.pagination {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-3);
		padding-top: var(--space-2);
	}

	.page-info {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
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

	.form-value {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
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

	label[for='u-password'] {
		margin-top: var(--space-2);
	}
	.form-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
	}
	.form-hint-warning {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}
</style>
