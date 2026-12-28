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
	import AuthHeading from '../AuthHeading.svelte';
	import { page } from '$app/state';
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { onDestroy, onMount, tick } from 'svelte';
	import Button from '#lib/components/Button.svelte';
	import Input from '#lib/components/Input.svelte';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { getReturnUrl } from '#lib/auth/guard.ts';
	import { api } from '#lib/api/client.ts';
	import { HttpError, isMfaChallenge } from '#lib/api/types.ts';
	import { themeStore } from '#lib/theme/store.svelte.ts';

	let email = $state('');
	let password = $state('');
	let loading = $state(false);
	let error = $state('');
	let rateLimitSeconds = $state(0);
	let rateLimitTimer: ReturnType<typeof setInterval> | null = null;

	// MFA challenge state
	let showMfaStep = $state(false);
	let mfaPendingToken = $state('');
	let totpCode = $state('');
	let useRecoveryCode = $state(false);
	let recoveryCode = $state('');
	let trustDevice = $state(false);
	let mfaError = $state('');
	let mfaLoading = $state(false);

	let totpInputRef: HTMLInputElement | undefined = $state(undefined);

	onMount(async () => {
		try {
			const status = await api.get<{ setupRequired: boolean }>('/api/setup/status');
			if (status.setupRequired) {
				await goto('/setup', { replaceState: true });
			}
		} catch {
			// Ignore — show login form normally
		}
	});

	const emailError = $derived(
		email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ? 'Enter a valid email address' : ''
	);
	const canSubmit = $derived(
		email.length > 0 && password.length > 0 && !emailError && !loading && rateLimitSeconds === 0
	);
	const canSubmitMfa = $derived(
		!mfaLoading &&
			rateLimitSeconds === 0 &&
			(useRecoveryCode ? recoveryCode.length > 0 : totpCode.length === 6)
	);

	function clearRateLimitTimer() {
		if (rateLimitTimer) {
			clearInterval(rateLimitTimer);
			rateLimitTimer = null;
		}
	}

	onDestroy(() => clearRateLimitTimer());

	function startRateLimitCountdown(seconds: number) {
		rateLimitSeconds = seconds;
		clearRateLimitTimer();
		rateLimitTimer = setInterval(() => {
			rateLimitSeconds--;
			if (rateLimitSeconds <= 0) {
				clearRateLimitTimer();
				rateLimitSeconds = 0;
			}
		}, 1000);
	}

	async function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		if (!canSubmit) return;

		error = '';
		loading = true;

		try {
			const result = await authService.login(email, password);
			password = '';

			if (isMfaChallenge(result)) {
				mfaPendingToken = result.mfaPendingToken;
				showMfaStep = true;
				loading = false;
				await tick();
				totpInputRef?.focus();
				return;
			}

			const returnUrl = getReturnUrl(page.url);
			await goto(returnUrl, { replaceState: true });
		} catch (err) {
			if (err instanceof HttpError) {
				if (err.status === 429) {
					const retryAfter = parseInt(err.body.message.match(/\d+/)?.[0] ?? '60', 10);
					startRateLimitCountdown(retryAfter);
					error = 'Too many attempts. Please wait before trying again.';
				} else if (err.status === 401 || err.status === 403) {
					error = 'Invalid email or password.';
				} else {
					error = err.body.message || 'An unexpected error occurred.';
				}
			} else {
				error = 'Unable to connect to the server. Please try again.';
			}
		} finally {
			loading = false;
		}
	}

	async function handleMfaSubmit(e: SubmitEvent) {
		e.preventDefault();
		if (!canSubmitMfa) return;

		mfaError = '';
		mfaLoading = true;

		try {
			await authService.verifyMfa(
				mfaPendingToken,
				useRecoveryCode ? undefined : totpCode || undefined,
				useRecoveryCode ? recoveryCode || undefined : undefined,
				trustDevice || undefined
			);
			const returnUrl = getReturnUrl(page.url);
			await goto(returnUrl, { replaceState: true });
		} catch (err) {
			if (err instanceof HttpError) {
				if (err.status === 429) {
					const retryAfter = parseInt(err.body.message.match(/\d+/)?.[0] ?? '60', 10);
					startRateLimitCountdown(retryAfter);
					mfaError = 'Too many attempts. Please wait before trying again.';
				} else if (err.status === 401) {
					const msg = (err.body.message ?? '').toLowerCase();
					if (msg.includes('expired') || msg.includes('invalid token')) {
						mfaError = 'Your verification session has expired. Please sign in again.';
						setTimeout(() => backToLogin(), 3000);
					} else {
						mfaError = 'Invalid code. Please try again.';
					}
				} else {
					mfaError = err.body.message || 'Verification failed.';
				}
			} else {
				mfaError = 'Unable to connect to the server. Please try again.';
			}
		} finally {
			mfaLoading = false;
		}
	}

	function handleTotpInput(e: Event) {
		const input = e.target as HTMLInputElement;
		totpCode = input.value.replace(/\D/g, '').slice(0, 6);
		input.value = totpCode;
	}

	function backToLogin() {
		showMfaStep = false;
		mfaPendingToken = '';
		totpCode = '';
		recoveryCode = '';
		mfaError = '';
		trustDevice = false;
		useRecoveryCode = false;
	}

	function toggleRecoveryMode() {
		useRecoveryCode = !useRecoveryCode;
		mfaError = '';
		totpCode = '';
		recoveryCode = '';
	}

	function cycleTheme() {
		const next =
			themeStore.preference === 'light'
				? 'dark'
				: themeStore.preference === 'dark'
					? 'system'
					: 'light';
		themeStore.setTheme(next);
	}
</script>

<div aria-live="polite" class="sr-only">
	{#if showMfaStep}Two-step verification required. Enter your authentication code.{/if}
</div>

{#if showMfaStep}
	<div class="login-card">
		<div class="login-header">
			<h1 class="login-title">Two-factor authentication</h1>
			<p class="login-subtitle">
				{#if useRecoveryCode}
					Enter one of your recovery codes
				{:else}
					Enter the code from your authenticator app
				{/if}
			</p>
		</div>

		<form onsubmit={handleMfaSubmit} class="login-form" novalidate>
			{#if mfaError}
				<div id="mfa-form-error" class="login-error" role="alert">
					{mfaError}
				</div>
			{/if}

			{#if rateLimitSeconds > 0}
				<div class="login-rate-limit" aria-live="polite">
					Try again in {rateLimitSeconds}s
				</div>
			{/if}

			{#if useRecoveryCode}
				<Input
					label="Recovery code"
					placeholder="XXXXX-XXXXX"
					autocomplete="off"
					bind:value={recoveryCode}
					disabled={mfaLoading}
					aria-describedby={mfaError ? 'mfa-form-error' : undefined}
				/>
			{:else}
				<div class="field-group">
					<label for="totp-code" class="field-label">Authentication code</label>
					<input
						id="totp-code"
						type="text"
						inputmode="numeric"
						autocomplete="one-time-code"
						placeholder="000000"
						maxlength="6"
						class="totp-input"
						value={totpCode}
						oninput={handleTotpInput}
						disabled={mfaLoading}
						bind:this={totpInputRef}
						aria-describedby={mfaError ? 'mfa-form-error' : undefined}
					/>
				</div>
			{/if}

			<label class="trust-device-label">
				<input
					type="checkbox"
					class="trust-device-checkbox"
					bind:checked={trustDevice}
					disabled={mfaLoading}
				/>
				<span class="trust-device-text">Remember this device for 30 days</span>
			</label>

			<Button
				type="submit"
				variant="primary"
				fullWidth
				loading={mfaLoading}
				disabled={!canSubmitMfa}
			>
				Verify
			</Button>
		</form>

		<div class="mfa-links">
			<button class="mfa-link" type="button" onclick={toggleRecoveryMode}>
				{useRecoveryCode ? 'Use authenticator code' : 'Use a recovery code'}
			</button>
			<button class="mfa-link" type="button" onclick={backToLogin}> Back to sign in </button>
		</div>
	</div>
{:else}
	<div class="login-card">
		<div class="login-header">
			<AuthHeading title="Nyravio" />
			<p class="login-subtitle">Sign in to your workspace</p>
		</div>

		<form onsubmit={handleSubmit} class="login-form" novalidate>
			{#if error}
				<div id="login-form-error" class="login-error" role="alert">
					{error}
				</div>
			{/if}

			{#if rateLimitSeconds > 0}
				<div class="login-rate-limit" aria-live="polite">
					Try again in {rateLimitSeconds}s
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
				aria-describedby={error ? 'login-form-error' : undefined}
			/>

			<Input
				type="password"
				label="Password"
				placeholder="Enter your password"
				autocomplete="current-password"
				required
				bind:value={password}
				disabled={loading}
				aria-describedby={error ? 'login-form-error' : undefined}
			/>

			<div class="forgot-password-row">
				<a href={resolve('/(auth)/forgot-password')} class="forgot-password-link"
					>Forgot password?</a
				>
			</div>

			<Button type="submit" variant="primary" fullWidth {loading} disabled={!canSubmit}>
				Sign in
			</Button>
		</form>

		<div class="login-footer">
			<button class="theme-toggle" onclick={cycleTheme} type="button">
				{#if themeStore.resolved === 'dark'}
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
						<circle cx="12" cy="12" r="5" />
						<line x1="12" y1="1" x2="12" y2="3" /><line x1="12" y1="21" x2="12" y2="23" />
						<line x1="4.22" y1="4.22" x2="5.64" y2="5.64" /><line
							x1="18.36"
							y1="18.36"
							x2="19.78"
							y2="19.78"
						/>
						<line x1="1" y1="12" x2="3" y2="12" /><line x1="21" y1="12" x2="23" y2="12" />
						<line x1="4.22" y1="19.78" x2="5.64" y2="18.36" /><line
							x1="18.36"
							y1="5.64"
							x2="19.78"
							y2="4.22"
						/>
					</svg>
				{:else}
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
						<path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z" />
					</svg>
				{/if}
				{themeStore.preference === 'system'
					? 'System'
					: themeStore.preference === 'dark'
						? 'Dark'
						: 'Light'}
			</button>
			<p class="login-byline">
				Developed by <a
					href="https://evacortex.ai"
					target="_blank"
					rel="noopener noreferrer"
					class="login-byline-link">EvaCortex Lab</a
				>
			</p>
		</div>
	</div>
{/if}

<style>
	.login-card {
		width: 100%;
		max-width: 400px;
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
	}

	.login-header {
		text-align: center;
	}

	.login-title {
		font-size: var(--font-size-2xl);
		font-weight: var(--font-weight-bold);
		color: var(--color-text-primary);
		margin: 0;
		letter-spacing: -0.03em;
	}

	.login-subtitle {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: var(--space-2) 0 0;
	}

	.login-byline {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: var(--space-1) 0 0;
	}

	.login-byline-link {
		color: var(--color-text-tertiary);
		text-decoration: underline;
		text-underline-offset: 2px;
	}

	.login-byline-link:hover {
		color: var(--color-accent);
	}

	.login-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
		background-color: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		padding: var(--space-6);
		box-shadow: var(--shadow-md);
	}

	.login-error {
		padding: var(--space-3);
		border-radius: var(--radius-md);
		background-color: var(--color-feedback-error-bg);
		border: 1px solid var(--color-feedback-error-border);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.login-rate-limit {
		text-align: center;
		padding: var(--space-2);
		font-size: var(--font-size-sm);
		color: var(--color-feedback-warning-fg);
		font-weight: var(--font-weight-medium);
		font-variant-numeric: tabular-nums;
	}

	.forgot-password-row {
		display: flex;
		justify-content: flex-end;
		margin-top: calc(-1 * var(--space-2));
	}

	.forgot-password-link {
		font-size: var(--font-size-xs);
		color: var(--color-link);
		text-decoration: none;
		padding: var(--space-0_5) var(--space-1);
		border-radius: var(--radius-sm);
	}

	.forgot-password-link:hover {
		text-decoration: underline;
	}

	.forgot-password-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.login-footer {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-3);
	}

	.theme-toggle {
		display: inline-flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-4);
		border-radius: var(--radius-full);
		border: 1px solid var(--color-border-subtle);
		background: none;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-xs);
		cursor: pointer;
		min-height: var(--space-10);
		transition:
			color var(--duration-fast) var(--ease-out),
			border-color var(--duration-fast) var(--ease-out);
	}
	.theme-toggle:hover {
		color: var(--color-text-secondary);
		border-color: var(--color-border-default);
	}
	.theme-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	/* MFA step styles */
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

	.totp-input {
		height: var(--space-12);
		padding: 0 var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface);
		font-size: var(--font-size-2xl);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		text-align: center;
		letter-spacing: 0.3em;
		font-variant-numeric: tabular-nums;
	}

	.totp-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.totp-input:disabled {
		opacity: 0.6;
		cursor: not-allowed;
	}

	.trust-device-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		cursor: pointer;
	}

	.trust-device-checkbox {
		width: var(--space-4);
		height: var(--space-4);
		accent-color: var(--color-accent-base);
		cursor: pointer;
	}

	.trust-device-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}

	.mfa-links {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
	}

	.mfa-link {
		background: none;
		border: none;
		color: var(--color-link);
		font-size: var(--font-size-sm);
		cursor: pointer;
		padding: var(--space-1) var(--space-2);
		border-radius: var(--radius-sm);
	}

	.mfa-link:hover {
		text-decoration: underline;
	}

	.mfa-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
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
</style>
