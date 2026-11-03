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
	import { page } from '$app/state';
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { onDestroy } from 'svelte';
	import Button from '#lib/components/Button.svelte';
	import Input from '#lib/components/Input.svelte';
	import { api } from '#lib/api/client.ts';
	import { HttpError } from '#lib/api/types.ts';

	const token = $derived(page.url.searchParams.get('token') ?? '');

	let newPassword = $state('');
	let confirmPassword = $state('');
	let loading = $state(false);
	let error = $state('');
	let success = $state(false);
	let redirectTimer: ReturnType<typeof setTimeout> | null = null;

	const passwordError = $derived.by(() => {
		if (!newPassword) return '';
		if (newPassword.length < 8) return 'Password must be at least 8 characters';
		if (newPassword.length > 1024) return 'Password must not exceed 1024 characters';
		if (!/[a-zA-Z\p{L}]/u.test(newPassword) || !/\d/.test(newPassword)) {
			return 'Password must contain at least one letter and one digit';
		}
		return '';
	});

	const confirmError = $derived(
		confirmPassword && newPassword !== confirmPassword ? 'Passwords do not match' : ''
	);

	const canSubmit = $derived(
		token.length > 0 &&
			newPassword.length >= 8 &&
			!passwordError &&
			confirmPassword.length > 0 &&
			!confirmError &&
			!loading
	);

	onDestroy(() => {
		if (redirectTimer) clearTimeout(redirectTimer);
	});

	async function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		if (!canSubmit) return;

		error = '';
		loading = true;

		try {
			await api.post('/api/auth/password-reset/confirm', { token, newPassword }, true);
			success = true;
			redirectTimer = setTimeout(() => {
				goto('/login', { replaceState: true });
			}, 3000);
		} catch (err) {
			if (err instanceof HttpError) {
				error = err.body.message || 'Failed to reset password.';
			} else {
				error = 'Unable to connect to the server. Please try again.';
			}
		} finally {
			loading = false;
		}
	}
</script>

{#if !token}
	<div class="reset-card">
		<div class="reset-header">
			<div class="error-icon">
				<svg
					width="40"
					height="40"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="1.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<circle cx="12" cy="12" r="10" />
					<line x1="12" y1="8" x2="12" y2="12" />
					<line x1="12" y1="16" x2="12.01" y2="16" />
				</svg>
			</div>
			<h1 class="reset-title">Invalid reset link</h1>
			<p class="reset-subtitle">
				This password reset link is missing or malformed. Please request a new one.
			</p>
		</div>
		<div class="reset-actions">
			<a href={resolve('/(auth)/forgot-password')} class="back-link">Request a new link</a>
		</div>
	</div>
{:else if success}
	<div class="reset-card">
		<div class="reset-header">
			<div class="success-icon">
				<svg
					width="40"
					height="40"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="1.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M22 11.08V12a10 10 0 1 1-5.93-9.14" />
					<path d="M22 4 12 14.01l-3-3" />
				</svg>
			</div>
			<h1 class="reset-title">Password updated</h1>
			<p class="reset-subtitle">
				Your password has been reset successfully. Redirecting to sign in...
			</p>
		</div>
		<div class="reset-actions">
			<a href={resolve('/(auth)/login')} class="back-link">Sign in now</a>
		</div>
	</div>
{:else}
	<div class="reset-card">
		<div class="reset-header">
			<h1 class="reset-title">Set a new password</h1>
			<p class="reset-subtitle">Choose a strong password for your account.</p>
		</div>

		<form onsubmit={handleSubmit} class="reset-form" novalidate>
			{#if error}
				<div id="reset-form-error" class="reset-error" role="alert">
					{error}
				</div>
			{/if}

			<Input
				type="password"
				label="New password"
				placeholder="Enter your new password"
				autocomplete="new-password"
				required
				autofocus
				bind:value={newPassword}
				error={passwordError}
				disabled={loading}
				aria-describedby="password-requirements"
			/>

			<Input
				type="password"
				label="Confirm password"
				placeholder="Re-enter your new password"
				autocomplete="new-password"
				required
				bind:value={confirmPassword}
				error={confirmError}
				disabled={loading}
				aria-describedby={error ? 'reset-form-error' : undefined}
			/>

			<p id="password-requirements" class="password-hint">
				At least 8 characters with one letter and one digit.
			</p>

			<Button type="submit" variant="primary" fullWidth {loading} disabled={!canSubmit}>
				Reset password
			</Button>
		</form>

		<div class="reset-actions">
			<a href={resolve('/(auth)/login')} class="back-link">Back to sign in</a>
		</div>
	</div>
{/if}

<style>
	.reset-card {
		width: 100%;
		max-width: 400px;
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
	}

	.reset-header {
		text-align: center;
	}

	.reset-title {
		font-size: var(--font-size-2xl);
		font-weight: var(--font-weight-bold);
		color: var(--color-text-primary);
		margin: 0;
		letter-spacing: -0.03em;
	}

	.reset-subtitle {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: var(--space-2) 0 0;
		line-height: var(--leading-relaxed);
	}

	.success-icon {
		color: var(--color-feedback-success-fg);
		margin-bottom: var(--space-3);
	}

	.error-icon {
		color: var(--color-feedback-warning-fg);
		margin-bottom: var(--space-3);
	}

	.reset-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
		background-color: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		padding: var(--space-6);
		box-shadow: var(--shadow-md);
	}

	.reset-error {
		padding: var(--space-3);
		border-radius: var(--radius-md);
		background-color: var(--color-feedback-error-bg);
		border: 1px solid var(--color-feedback-error-border);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.password-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		line-height: var(--leading-relaxed);
	}

	.reset-actions {
		display: flex;
		justify-content: center;
	}

	.back-link {
		font-size: var(--font-size-sm);
		color: var(--color-accent-text);
		text-decoration: none;
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-sm);
	}

	.back-link:hover {
		text-decoration: underline;
	}

	.back-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}
</style>
