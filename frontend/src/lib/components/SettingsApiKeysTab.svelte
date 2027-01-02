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
	import Button from '#lib/components/Button.svelte';
	import Spinner from '#lib/components/Spinner.svelte';

	interface ApiKeyStatus {
		hasKey: boolean;
		expiresAt: string;
		expired: boolean;
	}

	let status: ApiKeyStatus | null = $state(null);
	let isLoading = $state(true);
	let isGenerating = $state(false);
	let isRevoking = $state(false);
	let generatedKey: string | null = $state(null);
	let copied = $state(false);
	let expiresInDays = $state(90);
	let totpCode = $state('');
	let showMfaInput = $state(false);

	onMount(async () => {
		await loadStatus();
	});

	async function loadStatus() {
		try {
			status = await api.get<ApiKeyStatus>('/api/user/api-key');
		} catch {
			toast.error('Failed to load API key status');
		} finally {
			isLoading = false;
		}
	}

	async function handleGenerate() {
		isGenerating = true;
		generatedKey = null;
		try {
			const expiresAt =
				expiresInDays > 0 ? new Date(Date.now() + expiresInDays * 86_400_000).toISOString() : null;
			const body: Record<string, unknown> = { expiresAt };
			if (totpCode.trim()) {
				body.totpCode = totpCode.trim();
			}
			const result = await api.post<{ apiKey: string; expiresAt: string }>(
				'/api/user/api-key',
				body
			);
			generatedKey = result.apiKey;
			showMfaInput = false;
			totpCode = '';
			await loadStatus();
			toast.success('API key generated');
		} catch (err: unknown) {
			const httpErr = err as { status?: number; message?: string };
			if (httpErr.status === 403) {
				showMfaInput = true;
				toast.error('MFA verification required');
			} else {
				toast.error(httpErr.message ?? 'Failed to generate API key');
			}
		} finally {
			isGenerating = false;
		}
	}

	async function handleRevoke() {
		isRevoking = true;
		try {
			await api.delete('/api/user/api-key');
			status = { hasKey: false, expiresAt: '', expired: false };
			generatedKey = null;
			toast.success('API key revoked');
		} catch {
			toast.error('Failed to revoke API key');
		} finally {
			isRevoking = false;
		}
	}

	async function copyToClipboard() {
		if (!generatedKey) return;
		try {
			await navigator.clipboard.writeText(generatedKey);
			copied = true;
			setTimeout(() => (copied = false), 2000);
		} catch {
			toast.error('Failed to copy');
		}
	}

	function formatExpiry(iso: string): string {
		if (!iso) return 'No expiration';
		return new Date(iso).toLocaleDateString(undefined, {
			year: 'numeric',
			month: 'long',
			day: 'numeric'
		});
	}
</script>

{#if isLoading}
	<div class="tab-loading">
		<Spinner size="md" />
	</div>
{:else}
	<div class="settings-section">
		<h2 class="section-title">API Key</h2>
		<p class="section-desc">
			Use an API key to authenticate programmatic access to Nyravio. Only one key is active at a
			time.
		</p>

		{#if generatedKey}
			<div class="key-reveal">
				<p class="key-warning">Copy your API key now. It will not be shown again.</p>
				<div class="key-value-row">
					<code class="key-value">{generatedKey}</code>
					<Button variant="secondary" size="sm" onclick={copyToClipboard}>
						{copied ? 'Copied' : 'Copy'}
					</Button>
				</div>
			</div>
		{/if}

		{#if status?.hasKey}
			<div class="key-info">
				<div class="key-status-row">
					<span class="key-label">Status</span>
					{#if status.expired}
						<span class="key-badge key-expired">Expired</span>
					{:else}
						<span class="key-badge key-active">Active</span>
					{/if}
				</div>
				<div class="key-status-row">
					<span class="key-label">Expires</span>
					<span class="key-value-text">{formatExpiry(status.expiresAt)}</span>
				</div>
				<div class="key-actions">
					<Button variant="secondary" size="sm" loading={isGenerating} onclick={handleGenerate}>
						Regenerate
					</Button>
					<Button variant="ghost" size="sm" loading={isRevoking} onclick={handleRevoke}>
						Revoke
					</Button>
				</div>
			</div>
		{:else}
			<div class="key-generate">
				<div class="field-group">
					<label for="api-key-expiry" class="field-label">Expiration</label>
					<select id="api-key-expiry" class="field-select" bind:value={expiresInDays}>
						<option value={30}>30 days</option>
						<option value={60}>60 days</option>
						<option value={90}>90 days</option>
						<option value={180}>180 days</option>
						<option value={365}>1 year</option>
						<option value={0}>No expiration</option>
					</select>
				</div>

				{#if showMfaInput}
					<div class="field-group">
						<label for="api-key-totp" class="field-label">MFA code</label>
						<input
							id="api-key-totp"
							type="text"
							class="field-input"
							placeholder="Enter your 6-digit code"
							bind:value={totpCode}
							maxlength={6}
							autocomplete="one-time-code"
						/>
					</div>
				{/if}

				<Button variant="primary" size="sm" loading={isGenerating} onclick={handleGenerate}>
					Generate API Key
				</Button>
			</div>
		{/if}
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

	.key-reveal {
		background: var(--color-feedback-warning-subtle-bg, var(--color-surface-elevated));
		border: 1px solid var(--color-feedback-warning-border, var(--color-border-default));
		border-radius: var(--radius-md);
		padding: var(--space-4);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.key-warning {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-feedback-warning-fg, var(--color-text-primary));
		margin: 0;
	}

	.key-value-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.key-value {
		min-width: 0;
		flex: 1;
		font-size: var(--font-size-xs);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
		padding: var(--space-2) var(--space-3);
		word-break: break-all;
		font-family: var(--font-mono);
	}

	.key-info {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		padding: var(--space-4);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
	}

	.key-status-row {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.key-label {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		min-width: 80px;
	}

	.key-badge {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
	}

	.key-active {
		color: var(--color-feedback-success-fg);
		background: var(--color-feedback-success-subtle-bg, rgba(0, 128, 0, 0.1));
	}

	.key-expired {
		color: var(--color-feedback-error-fg, var(--color-interactive-destructive));
		background: var(--color-feedback-error-subtle-bg, rgba(255, 0, 0, 0.1));
	}

	.key-value-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.key-actions {
		flex-wrap: wrap;
		display: flex;
		gap: var(--space-2);
		margin-top: var(--space-1);
	}

	.key-generate {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		padding-top: var(--space-4);
		border-top: 1px solid var(--color-border-subtle);
		gap: var(--space-4);
	}

	.field-group {
		min-width: 0;
		flex: 0 1 14rem;
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.field-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.field-select,
	.field-input {
		height: var(--space-9);
		padding: 0 var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		min-width: 0;
		width: 100%;
		max-width: 16rem;
	}

	.field-select:focus,
	.field-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}
</style>
