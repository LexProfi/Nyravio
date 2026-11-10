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
	import { authService } from '#lib/auth/service.svelte.ts';
	import Button from '#lib/components/Button.svelte';
	import Spinner from '#lib/components/Spinner.svelte';

	interface Profile {
		id: string;
		email: string;
		displayName: string;
		role: string;
		mfaEnabled: boolean;
		createdAt: string;
	}

	let profile: Profile | null = $state(null);
	let isLoading = $state(true);
	let displayName = $state('');
	let isSaving = $state(false);
	const hasChanges = $derived.by(() => {
		if (!profile) return false;
		return displayName.trim() !== profile.displayName;
	});

	onMount(async () => {
		try {
			profile = await api.get<Profile>('/api/user/profile');
			displayName = profile.displayName;
		} catch {
			toast.error('Failed to load profile');
		} finally {
			isLoading = false;
		}
	});

	async function handleSave() {
		if (!hasChanges || isSaving) return;
		isSaving = true;
		try {
			const updated = await api.put<Profile>('/api/user/profile', {
				displayName: displayName.trim()
			});
			profile = updated;
			if (authService.user) {
				authService.user.displayName = updated.displayName;
			}
			toast.success('Profile updated');
		} catch {
			toast.error('Failed to update profile');
		} finally {
			isSaving = false;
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
		gap: var(--space-5);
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
		margin-top: calc(-1 * var(--space-3));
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

	.field-row {
		display: flex;
		gap: var(--space-2);
		align-items: center;
	}

	.field-input {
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
</style>
