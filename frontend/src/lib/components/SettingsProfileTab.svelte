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
	import { api, getApiBaseUrl, getAuthHeaders, fetchBlobUrl } from '#lib/api/client.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import Button from '#lib/components/Button.svelte';
	import Spinner from '#lib/components/Spinner.svelte';

	interface Profile {
		id: string;
		email: string;
		displayName: string;
		role: string;
		mfaEnabled: boolean;
		avatarUrl: string | null;
		createdAt: string;
	}

	let profile: Profile | null = $state(null);
	let isLoading = $state(true);
	let displayName = $state('');
	let isSaving = $state(false);
	let isUploadingAvatar = $state(false);
	let avatarInputRef: HTMLInputElement | undefined = $state(undefined);
	const hasChanges = $derived.by(() => {
		if (!profile) return false;
		return displayName.trim() !== profile.displayName;
	});

	let avatarBlobSrc = $state<string | null>(null);

	function loadAvatarBlob(url: string | null) {
		if (avatarBlobSrc) {
			URL.revokeObjectURL(avatarBlobSrc);
			avatarBlobSrc = null;
		}
		if (!url) return;
		fetchBlobUrl(url, 'avatar')
			.then((blobUrl) => {
				avatarBlobSrc = blobUrl;
			})
			.catch(() => {
				avatarBlobSrc = null;
			});
	}

	const initials = $derived.by(() => {
		const name = profile?.displayName ?? '';
		return name.charAt(0).toUpperCase() || '?';
	});

	onMount(() => {
		api
			.get<Profile>('/api/user/profile')
			.then((p) => {
				profile = p;
				displayName = p.displayName;
				loadAvatarBlob(p.avatarUrl);
			})
			.catch(() => {
				toast.error('Failed to load profile');
			})
			.finally(() => {
				isLoading = false;
			});
		return () => {
			if (avatarBlobSrc) URL.revokeObjectURL(avatarBlobSrc);
		};
	});

	async function handleSave() {
		if (!hasChanges || isSaving) return;
		isSaving = true;
		const guard = authService.createSessionGuard();
		try {
			const updated = await api.put<Profile>('/api/user/profile', {
				displayName: displayName.trim()
			});
			if (!guard.isValid()) return;
			profile = updated;
			if (authService.user) {
				authService.user.displayName = updated.displayName;
			}
			toast.success('Profile updated');
		} catch {
			if (!guard.isValid()) return;
			toast.error('Failed to update profile');
		} finally {
			isSaving = false;
		}
	}

	function triggerAvatarUpload() {
		avatarInputRef?.click();
	}

	async function handleAvatarChange(e: Event) {
		const input = e.target as HTMLInputElement;
		const file = input.files?.[0];
		if (!file) return;
		input.value = '';

		if (file.size > 2 * 1024 * 1024) {
			toast.error('Avatar must be under 2 MB');
			return;
		}
		if (!['image/jpeg', 'image/png', 'image/gif', 'image/webp'].includes(file.type)) {
			toast.error('Only JPEG, PNG, GIF, and WebP images are allowed');
			return;
		}

		isUploadingAvatar = true;
		const guard = authService.createSessionGuard();
		try {
			const formData = new FormData();
			formData.append('file', file);

			const url = `${getApiBaseUrl()}/api/user/profile/avatar`;
			const headers = getAuthHeaders();
			delete headers['Content-Type'];

			const response = await fetch(url, {
				method: 'POST',
				headers,
				body: formData,
				signal: authService.getSessionSignal()
			});
			if (!guard.isValid()) return;
			if (!response.ok) {
				const body = await response.json().catch(() => null);
				throw new Error(body?.message ?? 'Upload failed');
			}
			const updated: Profile = await response.json();
			if (!guard.isValid()) return;
			profile = updated;
			authService.updateAvatarUrl(updated.avatarUrl);
			loadAvatarBlob(updated.avatarUrl);
			toast.success('Avatar updated');
		} catch (err) {
			if (!guard.isValid()) return;
			const msg = err instanceof Error ? err.message : 'Failed to upload avatar';
			toast.error(msg);
		} finally {
			isUploadingAvatar = false;
		}
	}

	async function handleRemoveAvatar() {
		isUploadingAvatar = true;
		const guard = authService.createSessionGuard();
		try {
			const updated = await api.delete<Profile>('/api/user/profile/avatar');
			if (!guard.isValid()) return;
			profile = updated;
			authService.updateAvatarUrl(null);
			loadAvatarBlob(null);
			toast.success('Avatar removed');
		} catch {
			if (!guard.isValid()) return;
			toast.error('Failed to remove avatar');
		} finally {
			isUploadingAvatar = false;
		}
	}
</script>

{#if isLoading}
	<div class="tab-loading">
		<Spinner size="md" />
	</div>
{:else if profile}
	<div class="settings-section">
		<h2 class="section-title">Profile</h2>
		<p class="section-desc">Your personal information visible to other users.</p>

		<div class="field-group">
			<span class="field-label">Avatar</span>
			<div class="avatar-row">
				<div class="avatar-preview" aria-label="Profile avatar">
					{#if avatarBlobSrc}
						<img src={avatarBlobSrc} alt="Avatar" class="avatar-image" />
					{:else}
						<span class="avatar-initials">{initials}</span>
					{/if}
				</div>
				<div class="avatar-actions">
					<input
						bind:this={avatarInputRef}
						type="file"
						accept="image/jpeg,image/png,image/gif,image/webp"
						class="sr-only"
						onchange={handleAvatarChange}
						aria-label="Upload avatar"
					/>
					<Button
						variant="secondary"
						size="sm"
						loading={isUploadingAvatar}
						onclick={triggerAvatarUpload}
					>
						{profile?.avatarUrl ? 'Change' : 'Upload'}
					</Button>
					{#if profile?.avatarUrl}
						<Button
							variant="ghost"
							size="sm"
							disabled={isUploadingAvatar}
							onclick={handleRemoveAvatar}
						>
							Remove
						</Button>
					{/if}
				</div>
			</div>
			<span class="field-hint">JPEG, PNG, GIF, or WebP. Max 2 MB.</span>
		</div>

		<div class="field-group">
			<label for="profile-name" class="field-label">Display name</label>
			<div class="field-row">
				<input
					id="profile-name"
					type="text"
					class="field-input"
					bind:value={displayName}
					minlength={2}
					maxlength={100}
					disabled={isSaving}
				/>
				<Button
					variant="primary"
					size="sm"
					loading={isSaving}
					disabled={!hasChanges || displayName.trim().length < 2}
					onclick={handleSave}
				>
					Save
				</Button>
			</div>
			<span class="field-hint">2–100 characters</span>
		</div>

		<div class="field-group">
			<span class="field-label">Email</span>
			<div class="field-value">{profile.email}</div>
			<span class="field-hint">Email cannot be changed from settings</span>
		</div>

		<div class="field-group">
			<span class="field-label">Role</span>
			<div class="field-value role-badge">{profile.role}</div>
		</div>

		<div class="field-group">
			<span class="field-label">MFA</span>
			<div class="field-value">
				{#if profile.mfaEnabled}
					<span class="mfa-status mfa-enabled">Enabled</span>
				{:else}
					<span class="mfa-status mfa-disabled">Not enabled</span>
				{/if}
			</div>
		</div>

		<div class="field-group">
			<span class="field-label">Account created</span>
			<div class="field-value">
				{new Date(profile.createdAt).toLocaleDateString(undefined, {
					year: 'numeric',
					month: 'long',
					day: 'numeric'
				})}
			</div>
		</div>
	</div>
{/if}

<style>
	.tab-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-12) 0;
	}

	.settings-section {
		display: flex;
		flex-direction: column;
		gap: 0;
	}

	.section-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.section-desc {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0;
		margin-block: var(--space-1) var(--space-3);
	}

	.field-group {
		padding-block: var(--space-3);
		border-top: 1px solid var(--color-border-subtle);
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.field-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.field-row {
		display: flex;
		gap: var(--space-2);
		align-items: center;
	}

	.field-input {
		min-width: 0;
		flex: 1;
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

	.field-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.avatar-row {
		display: flex;
		align-items: center;
		gap: var(--space-4);
	}

	.avatar-preview {
		width: 3rem;
		height: 3rem;
		border-radius: var(--radius-full);
		background: var(--color-accent-subtle-bg);
		display: flex;
		align-items: center;
		justify-content: center;
		overflow: hidden;
		flex-shrink: 0;
		border: 2px solid var(--color-border-subtle);
	}

	.avatar-image {
		width: 100%;
		height: 100%;
		object-fit: cover;
	}

	.avatar-initials {
		font-size: var(--font-size-xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-accent-emphasis);
	}

	.avatar-actions {
		position: relative;
		flex-wrap: wrap;
		display: flex;
		gap: var(--space-2);
		align-items: center;
	}

	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border-width: 0;
	}

	.field-value {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.role-badge {
		display: inline-block;
		font-size: var(--font-size-xs);
		color: var(--color-accent-emphasis);
		background: var(--color-accent-subtle-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		width: fit-content;
	}

	.mfa-status {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
	}

	.mfa-enabled {
		color: var(--color-feedback-success-fg);
	}

	.mfa-disabled {
		color: var(--color-text-tertiary);
	}
	.field-row {
		max-width: 32rem;
	}
	@container (min-width:36rem) {
		.field-group {
			display: grid;
			grid-template-columns: 30% minmax(0, 1fr);
			column-gap: var(--space-6);
			align-items: center;
		}
		.field-hint {
			grid-column: 2;
		}
	}
</style>
