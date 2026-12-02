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
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { onMount } from 'svelte';
	import Button from '#lib/components/Button.svelte';
	import Input from '#lib/components/Input.svelte';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { api } from '#lib/api/client.ts';
	import { HttpError, type LoginResponse } from '#lib/api/types.ts';
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import Spinner from '#lib/components/Spinner.svelte';

	interface FieldError {
		field: string;
		message: string;
	}

	let displayName = $state('');
	let email = $state('');
	let password = $state('');
	let confirmPassword = $state('');
	let setupToken = $state('');
	let showTokenField = $state(false);
	let loading = $state(false);
	let checking = $state(true);
	let error = $state('');
	let fieldErrors = $state<Record<string, string>>({});

	const emailError = $derived(
		fieldErrors['email'] ||
			(email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ? 'Enter a valid email address' : '')
	);
	const passwordError = $derived(
		fieldErrors['password'] ||
			(password && password.length < 8 ? 'Password must be at least 8 characters' : '')
	);
	const confirmError = $derived(
		confirmPassword && password !== confirmPassword ? 'Passwords do not match' : ''
	);
	const displayNameError = $derived(fieldErrors['displayName'] || '');
	const canSubmit = $derived(
		displayName.trim().length > 0 &&
			email.length > 0 &&
			!emailError &&
			password.length >= 8 &&
			!passwordError &&
			confirmPassword === password &&
			!loading
	);

	onMount(async () => {
		try {
			const status = await api.get<{ setupRequired: boolean }>('/api/setup/status');
			if (!status.setupRequired) {
				await goto('/login', { replaceState: true });
				return;
			}
		} catch {
			// If check fails, show the form anyway — the POST will fail with a clear error if setup is done
		}
		checking = false;
	});

	function parseFieldErrors(raw: unknown): Record<string, string> {
		if (!raw) return {};
		if (Array.isArray(raw)) {
			const result: Record<string, string> = {};
			for (const e of raw as FieldError[]) {
				if (e.field && e.message) result[e.field] = e.message;
			}
			return result;
		}
		return raw as Record<string, string>;
	}

	async function handleSubmit(e: SubmitEvent) {
		e.preventDefault();
		if (!canSubmit) return;

		error = '';
		fieldErrors = {};
		loading = true;

		try {
			const headers: Record<string, string> = {};
			if (setupToken.trim()) {
				headers['X-Setup-Token'] = setupToken.trim();
			}
			const response = await api.post<LoginResponse>(
				'/api/setup',
				{
					email: email.trim(),
					displayName: displayName.trim(),
					password
				},
				true,
				headers
			);
			await authService.createSession(response);
			await goto('/', { replaceState: true });
		} catch (err) {
			if (err instanceof HttpError) {
				if (err.status === 409) {
					await goto('/login', { replaceState: true });
					return;
				}
				if (err.status === 403) {
					showTokenField = true;
					error = setupToken.trim()
						? 'Invalid setup token. Check the NYRAVIO_SETUP_TOKEN value in your server configuration.'
						: 'Setup access is restricted. Enter the setup token from your server configuration, or contact your administrator.';
				} else if (err.status === 400 && err.body.fieldErrors) {
					fieldErrors = parseFieldErrors(err.body.fieldErrors);
					error = 'Please correct the errors below.';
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

{#if checking}
	<div class="setup-loading" aria-live="polite">
		<Spinner size="lg" />
	</div>
{:else}
	<div class="setup-card">
		<div class="setup-header">
			<svg class="setup-logo" width="48" height="48" viewBox="0 0 32 32" aria-hidden="true">
				<rect width="32" height="32" rx="7" fill="var(--color-accent-emphasis)" />
				<path
					d="M10 22V10l12 12V10"
					stroke="#fff"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					fill="none"
				/>
			</svg>
			<h1 class="setup-title">Welcome to Nyravio</h1>
			<p class="setup-subtitle">Create your administrator account to get started</p>
			<p class="setup-byline">
				Developed by <a
					href="https://evacortex.ai"
					target="_blank"
					rel="noopener noreferrer"
					class="setup-byline-link">EvaCortex Lab</a
				>
			</p>
		</div>

		<form onsubmit={handleSubmit} class="setup-form" novalidate>
			{#if error}
				<div id="setup-form-error" class="setup-error" role="alert">
					{error}
				</div>
			{/if}

			{#if showTokenField}
				<Input
					type="password"
					label="Setup Token"
					placeholder="Paste NYRAVIO_SETUP_TOKEN value"
					autocomplete="off"
					bind:value={setupToken}
					disabled={loading}
				/>
			{/if}

			<Input
				type="text"
				label="Display Name"
				placeholder="Your name"
				autocomplete="name"
				required
				autofocus
				bind:value={displayName}
				error={displayNameError}
				disabled={loading}
			/>

			<Input
				type="email"
				label="Email"
				placeholder="admin@example.com"
				autocomplete="email"
				required
				bind:value={email}
				error={emailError}
				disabled={loading}
			/>

			<Input
				type="password"
				label="Password"
				placeholder="At least 8 characters"
				autocomplete="new-password"
				required
				bind:value={password}
				error={passwordError}
				disabled={loading}
			/>

			<Input
				type="password"
				label="Confirm Password"
				placeholder="Re-enter your password"
				autocomplete="new-password"
				required
				bind:value={confirmPassword}
				error={confirmError}
				disabled={loading}
			/>

			<Button type="submit" variant="primary" fullWidth {loading} disabled={!canSubmit}>
				Create Account
			</Button>
		</form>

		<div class="setup-footer">
			<a href={resolve('/(auth)/login')} class="setup-link">Already set up? Sign in</a>
		</div>

		<div class="setup-footer">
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
		</div>
	</div>
{/if}

<style>
	.setup-loading {
		display: flex;
		align-items: center;
		justify-content: center;
	}

	.setup-card {
		width: 100%;
		max-width: 400px;
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
	}

	.setup-header {
		text-align: center;
	}

	.setup-logo {
		margin-bottom: var(--space-3);
	}

	.setup-title {
		font-size: var(--font-size-2xl);
		font-weight: var(--font-weight-bold);
		color: var(--color-text-primary);
		margin: 0;
		letter-spacing: -0.03em;
	}

	.setup-subtitle {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: var(--space-2) 0 0;
	}

	.setup-byline {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: var(--space-1) 0 0;
	}

	.setup-byline-link {
		color: var(--color-text-tertiary);
		text-decoration: underline;
		text-underline-offset: 2px;
	}

	.setup-byline-link:hover {
		color: var(--color-accent);
	}

	.setup-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
		background-color: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		padding: var(--space-6);
		box-shadow: var(--shadow-md);
	}

	.setup-error {
		padding: var(--space-3);
		border-radius: var(--radius-md);
		background-color: var(--color-feedback-error-bg);
		border: 1px solid var(--color-feedback-error-border);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.setup-footer {
		display: flex;
		justify-content: center;
	}

	.setup-link {
		font-size: var(--font-size-sm);
		color: var(--color-accent-base);
		text-decoration: none;
		transition: color var(--duration-fast) var(--ease-out);
	}
	.setup-link:hover {
		color: var(--color-accent-hover);
		text-decoration: underline;
	}
	.setup-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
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
</style>
