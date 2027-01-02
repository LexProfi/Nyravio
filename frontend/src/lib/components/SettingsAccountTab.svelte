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
	import { toast } from 'svelte-sonner';
	import { api } from '#lib/api/client.ts';
	import { HttpError } from '#lib/api/types.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import Button from '#lib/components/Button.svelte';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';
	import MfaEnrollment from '#lib/components/MfaEnrollment.svelte';
	import Spinner from '#lib/components/Spinner.svelte';

	interface UserProfile {
		id: string;
		email: string;
		displayName: string;
		role: string;
		mfaEnabled: boolean;
		createdAt: string;
	}

	interface Session {
		id: string;
		userAgent: string;
		ipAddress: string;
		createdAt: string;
		lastActiveAt: string;
		expiresAt: string;
		current: boolean;
	}

	// Password change
	let currentPassword = $state('');
	let newPassword = $state('');
	let confirmPassword = $state('');
	let isChangingPassword = $state(false);
	let passwordError = $state('');
	const passwordMatch = $derived(newPassword === confirmPassword);
	const canChangePassword = $derived(
		currentPassword.length > 0 && newPassword.length >= 8 && passwordMatch && !isChangingPassword
	);

	// MFA
	let mfaEnabled = $state(false);
	let isLoadingProfile = $state(true);

	// Data export
	let isExporting = $state(false);

	// Account deletion
	let deletePassword = $state('');
	let isDeletingAccount = $state(false);
	let showDeleteConfirm = $state(false);
	let deleteError = $state('');

	// Sessions
	let sessions: Session[] = $state([]);
	let isLoadingSessions = $state(true);
	let revokingSessionId: string | null = $state(null);
	let showRevokeAllConfirm = $state(false);
	let isRevokingAll = $state(false);

	onMount(async () => {
		await Promise.all([loadProfile(), loadSessions()]);
	});

	async function loadProfile() {
		isLoadingProfile = true;
		try {
			const profile = await api.get<UserProfile>('/api/user/profile');
			mfaEnabled = profile.mfaEnabled;
		} catch {
			// Non-critical
		} finally {
			isLoadingProfile = false;
		}
	}

	async function loadSessions() {
		isLoadingSessions = true;
		try {
			sessions = await api.get<Session[]>('/api/user/sessions');
		} catch {
			toast.error('Failed to load sessions');
		} finally {
			isLoadingSessions = false;
		}
	}

	async function handleChangePassword() {
		if (!canChangePassword) return;
		isChangingPassword = true;
		passwordError = '';
		try {
			await api.post('/api/user/profile/change-password', {
				currentPassword,
				newPassword
			});
			toast.success('Password changed successfully');
			currentPassword = '';
			newPassword = '';
			confirmPassword = '';
		} catch (err) {
			if (err instanceof HttpError) {
				passwordError = err.body.message || 'Failed to change password';
			} else {
				passwordError = 'Failed to change password';
			}
		} finally {
			isChangingPassword = false;
		}
	}

	async function handleRevokeSession(sessionId: string) {
		revokingSessionId = sessionId;
		try {
			await api.delete(`/api/user/sessions/${encodeURIComponent(sessionId)}`);
			sessions = sessions.filter((s) => s.id !== sessionId);
			toast.success('Session revoked');
		} catch {
			toast.error('Failed to revoke session');
		} finally {
			revokingSessionId = null;
		}
	}

	async function handleRevokeAll() {
		isRevokingAll = true;
		try {
			await api.delete('/api/user/sessions');
			sessions = sessions.filter((s) => s.current);
			toast.success('All other sessions revoked');
		} catch {
			toast.error('Failed to revoke sessions');
		} finally {
			isRevokingAll = false;
			showRevokeAllConfirm = false;
		}
	}

	async function handleExportData() {
		isExporting = true;
		try {
			const data = await api.get<Record<string, unknown>>('/api/user/profile/data-export');
			const json = JSON.stringify(data, null, 2);
			const blob = new Blob([json], { type: 'application/json' });
			const url = URL.createObjectURL(blob);
			const anchor = document.createElement('a');
			anchor.href = url;
			anchor.download = `nyravio-data-export-${new Date().toISOString().slice(0, 10)}.json`;
			document.body.appendChild(anchor);
			anchor.click();
			document.body.removeChild(anchor);
			URL.revokeObjectURL(url);
			toast.success('Data exported successfully');
		} catch {
			toast.error('Failed to export data');
		} finally {
			isExporting = false;
		}
	}

	async function handleDeleteAccount() {
		if (!deletePassword) return;
		isDeletingAccount = true;
		deleteError = '';
		try {
			await api.post('/api/user/profile/delete-account', {
				password: deletePassword
			});
			toast.success('Account scheduled for deletion');
			// Account deletion always redirects regardless of LogoutResult —
			// the account is gone, there is no session to preserve.
			await authService.logout();
			window.location.href = '/login';
		} catch (err) {
			if (err instanceof HttpError) {
				deleteError = err.body.message || 'Failed to delete account';
			} else {
				deleteError = 'Failed to delete account';
			}
		} finally {
			isDeletingAccount = false;
		}
	}

	function parseUserAgent(ua: string): string {
		if (!ua) return 'Unknown device';
		if (ua.includes('Edg')) return 'Edge';
		if (ua.includes('Chrome')) return 'Chrome';
		if (ua.includes('Firefox')) return 'Firefox';
		if (ua.includes('Safari')) return 'Safari';
		return 'Browser';
	}
</script>

<div class="settings-sections">
	<!-- Password Change -->
	<div class="settings-section">
		<h2 class="section-title">Change password</h2>
		<form
			class="password-form"
			onsubmit={(e) => {
				e.preventDefault();
				handleChangePassword();
			}}
		>
			{#if passwordError}
				<div class="form-error" role="alert">{passwordError}</div>
			{/if}

			<div class="field-group">
				<label for="current-password" class="field-label">Current password</label>
				<input
					id="current-password"
					type="password"
					class="field-input"
					autocomplete="current-password"
					bind:value={currentPassword}
					disabled={isChangingPassword}
				/>
			</div>

			<div class="field-group">
				<label for="new-password" class="field-label">New password</label>
				<input
					id="new-password"
					type="password"
					class="field-input"
					autocomplete="new-password"
					bind:value={newPassword}
					disabled={isChangingPassword}
				/>
				{#if newPassword && newPassword.length < 8}
					<span class="field-error">Must be at least 8 characters</span>
				{/if}
			</div>

			<div class="field-group">
				<label for="confirm-password" class="field-label">Confirm new password</label>
				<input
					id="confirm-password"
					type="password"
					class="field-input"
					autocomplete="new-password"
					bind:value={confirmPassword}
					disabled={isChangingPassword}
				/>
				{#if confirmPassword && !passwordMatch}
					<span class="field-error">Passwords do not match</span>
				{/if}
			</div>

			<Button
				type="submit"
				variant="primary"
				size="sm"
				loading={isChangingPassword}
				disabled={!canChangePassword}
			>
				Change password
			</Button>
		</form>
	</div>

	<!-- Two-Factor Authentication -->
	<div class="settings-section">
		<h2 class="section-title">Two-factor authentication</h2>
		{#if isLoadingProfile}
			<div class="tab-loading">
				<Spinner size="sm" />
			</div>
		{:else}
			<MfaEnrollment
				{mfaEnabled}
				onMfaChange={() => {
					mfaEnabled = true;
				}}
			/>
		{/if}
	</div>

	<!-- Active Sessions -->
	<div class="settings-section">
		<div class="section-header">
			<div>
				<h2 class="section-title">Active sessions</h2>
				<p class="section-desc">Manage your active sessions across devices.</p>
			</div>
			{#if sessions.length > 1}
				<Button
					variant="destructive"
					size="sm"
					loading={isRevokingAll}
					onclick={() => (showRevokeAllConfirm = true)}
				>
					Revoke all others
				</Button>
			{/if}
		</div>

		{#if isLoadingSessions}
			<div class="tab-loading">
				<Spinner size="sm" />
			</div>
		{:else if sessions.length === 0}
			<p class="empty-text">No active sessions found.</p>
		{:else}
			<div class="session-list">
				{#each sessions as session (session.id)}
					<div class="session-row" class:session-current={session.current}>
						<div class="session-info">
							<div class="session-device">
								{parseUserAgent(session.userAgent)}
								{#if session.current}
									<span class="session-badge">Current</span>
								{/if}
							</div>
							<div class="session-meta">
								<span>{session.ipAddress}</span>
								<span>&middot;</span>
								<span
									>Active {formatTimestamp(
										session.lastActiveAt,
										displaySettingsStore.timestampFormat
									)}</span
								>
							</div>
						</div>
						{#if !session.current}
							<Button
								variant="ghost"
								size="sm"
								loading={revokingSessionId === session.id}
								onclick={() => handleRevokeSession(session.id)}
							>
								Revoke
							</Button>
						{/if}
					</div>
				{/each}
			</div>
		{/if}
	</div>

	<!-- Data Export -->
	<div class="settings-section">
		<div>
			<h2 class="section-title">Export your data</h2>
			<p class="section-desc">
				Download a copy of your account data including profile, preferences, and settings.
			</p>
		</div>
		<div>
			<Button variant="secondary" size="sm" loading={isExporting} onclick={handleExportData}>
				Export data
			</Button>
		</div>
	</div>

	<!-- Account Deletion -->
	<div class="settings-section">
		<div>
			<h2 class="section-title danger-title">Delete account</h2>
			<p class="section-desc">
				Permanently delete your account and all associated data. This action has a 30-day grace
				period during which your account can be recovered.
			</p>
		</div>
		{#if !showDeleteConfirm}
			<div>
				<Button variant="destructive" size="sm" onclick={() => (showDeleteConfirm = true)}>
					Delete account
				</Button>
			</div>
		{:else}
			<div class="delete-confirm-form">
				{#if deleteError}
					<div class="form-error" role="alert">{deleteError}</div>
				{/if}
				<div class="field-group">
					<label for="delete-password" class="field-label">Enter your password to confirm</label>
					<input
						id="delete-password"
						type="password"
						class="field-input"
						autocomplete="current-password"
						bind:value={deletePassword}
						disabled={isDeletingAccount}
					/>
				</div>
				<div class="delete-confirm-actions">
					<Button
						variant="destructive"
						size="sm"
						loading={isDeletingAccount}
						disabled={!deletePassword}
						onclick={handleDeleteAccount}
					>
						Confirm deletion
					</Button>
					<Button
						variant="ghost"
						size="sm"
						onclick={() => {
							showDeleteConfirm = false;
							deletePassword = '';
							deleteError = '';
						}}
					>
						Cancel
					</Button>
				</div>
			</div>
		{/if}
	</div>
</div>

<ConfirmDialog
	open={showRevokeAllConfirm}
	title="Revoke all other sessions"
	message="All sessions except your current one will be signed out. This is useful if you suspect unauthorized access."
	confirmLabel="Revoke all"
	variant="destructive"
	onconfirm={handleRevokeAll}
	oncancel={() => (showRevokeAllConfirm = false)}
/>

<style>
	.settings-sections {
		display: flex;
		flex-direction: column;
		gap: 0;
	}

	.settings-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.section-header {
		flex-wrap: wrap;
		display: flex;
		align-items: flex-start;
		justify-content: space-between;
		gap: var(--space-3);
	}

	.section-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.section-desc {
		font-size: var(--font-size-xs);
		line-height: var(--leading-relaxed);
		color: var(--color-text-secondary);
		margin: var(--space-1) 0 0;
	}

	.password-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		max-width: 28rem;
		min-width: 0;
	}

	.form-error {
		padding: var(--space-2_5) var(--space-3);
		border-radius: var(--radius-md);
		background-color: var(--color-feedback-error-bg);
		border: 1px solid var(--color-feedback-error-border);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.field-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.field-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.field-input {
		width: 100%;
		min-width: 0;
		height: var(--space-10);
		padding: 0 var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.field-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.field-error {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
	}

	.tab-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-6) 0;
	}

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.session-list {
		max-height: min(50dvh, 24rem);
		overflow: auto;
		scrollbar-width: thin;
		border-block: 1px solid var(--color-border-subtle);
	}

	.session-row {
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
		padding: var(--space-2) var(--space-3);
	}

	.session-row + .session-row {
		border-top: 1px solid var(--color-border-subtle);
	}
	.session-current {
		background: var(--color-accent-subtle-bg);
	}

	.session-info {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		min-width: 0;
	}

	.session-device {
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.session-badge {
		font-size: var(--font-size-xs);
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-1_5);
		border-radius: var(--radius-full);
		border: 1px solid var(--color-accent-base);
	}

	.session-meta {
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		gap: var(--space-1);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.danger-title {
		color: var(--color-feedback-error-fg);
	}

	.delete-confirm-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		max-width: 28rem;
		min-width: 0;
	}

	.delete-confirm-actions {
		flex-wrap: wrap;
		display: flex;
		gap: var(--space-2);
	}

	.settings-section {
		padding-block: var(--space-4);
		border-bottom: 1px solid var(--color-border-subtle);
	}
	.settings-section:first-child {
		padding-top: var(--space-1);
	}
	.password-form :global(button) {
		align-self: flex-start;
	}
	@container (min-width:48rem) {
		.settings-section {
			display: grid;
			grid-template-columns: 30% minmax(0, 1fr);
			gap: var(--space-6);
			align-items: start;
		}
		.section-header {
			flex-direction: column;
		}
	}
</style>
