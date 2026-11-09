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
	import { resolve } from '$app/paths';
	import Button from '#lib/components/Button.svelte';
	import Input from '#lib/components/Input.svelte';
	import { api } from '#lib/api/client.ts';
	import { HttpError } from '#lib/api/types.ts';

	let email = $state('');
	let loading = $state(false);
	let error = $state('');
	let submitted = $state(false);

	const emailError = $derived(
		email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ? 'Enter a valid email address' : ''
	);
	const canSubmit = $derived(email.length > 0 && !emailError && !loading);

	async function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		if (!canSubmit) return;

		error = '';
		loading = true;

		try {
			await api.post('/api/auth/password-reset/request', { email: email.trim() }, true);
			submitted = true;
		} catch (err) {
			error = err instanceof HttpError && err.status === 503
				? 'Password reset is not configured. Contact your administrator.'
				: 'Unable to connect to the server. Please try again.';
		} finally {
			loading = false;
		}
	}
</script>

{#if submitted}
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
					<rect x="2" y="4" width="20" height="16" rx="2" />
					<path d="m22 7-8.97 5.7a1.94 1.94 0 0 1-2.06 0L2 7" />
				</svg>
			</div>
			<h1 class="reset-title">Check your email</h1>
			<p class="reset-subtitle">
				If an account exists for <strong>{email}</strong>, we sent a password reset link. The link
				expires in 15 minutes.
			</p>
		</div>

		<div class="reset-actions">
			<a href={resolve('/(auth)/login')} class="back-link">Back to sign in</a>
		</div>
	</div>
{:else}
	<div class="reset-card">
		<div class="reset-header">
			<h1 class="reset-title">Reset your password</h1>
			<p class="reset-subtitle">
				Enter your email address and we'll send you a link to reset your password.
			</p>
		</div>

		<form onsubmit={handleSubmit} class="reset-form" novalidate>
			{#if error}
				<div id="reset-form-error" class="reset-error" role="alert">
					{error}
				</div>
			{/if}

			<Input
				type="email"
				label="Email"
				placeholder="you@example.com"
				autocomplete="email"
				required
				autofocus
				bind:value={email}
				error={emailError}
				disabled={loading}
				aria-describedby={error ? 'reset-form-error' : undefined}
			/>

			<Button type="submit" variant="primary" fullWidth {loading} disabled={!canSubmit}>
				Send reset link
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

	.reset-subtitle strong {
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
	}

	.success-icon {
		color: var(--color-accent);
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
