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
	import QRCode from 'qrcode';
	import { api } from '#lib/api/client.ts';
	import { HttpError } from '#lib/api/types.ts';
	import type {
		MfaEnrollResponse,
		MfaRecoveryCodesResponse,
		TrustedDevice
	} from '#lib/api/types.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import { errorStore } from '#lib/errors/store.svelte.ts';
	import { formatTimestamp } from '#lib/utils/time.ts';
	import Button from './Button.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';
	import Spinner from './Spinner.svelte';

	interface Props {
		mfaEnabled: boolean;
		onMfaChange?: () => void;
	}

	let { mfaEnabled, onMfaChange }: Props = $props();

	type Step = 'idle' | 'enrolling' | 'showingCodes';
	let step: Step = $state('idle');
	let enrollData: MfaEnrollResponse | null = $state(null);
	let qrDataUrl = $state('');
	let verifyCode = $state('');
	let verifyError = $state('');
	let verifyLoading = $state(false);
	let recoveryCodes: string[] = $state([]);
	let codesConfirmed = $state(false);
	let isStartingEnrollment = $state(false);
	let isRegenerating = $state(false);
	let showRegenerateConfirm = $state(false);

	// Trusted devices
	let trustedDevices: TrustedDevice[] = $state([]);
	let isLoadingDevices = $state(false);
	let revokingDeviceId: string | null = $state(null);
	let showRevokeAllDevicesConfirm = $state(false);
	let isRevokingAllDevices = $state(false);
	let requiresSignIn = $state(false);

	$effect(() => {
		if (step === 'showingCodes' && requiresSignIn && errorStore.sessionExpired) {
			errorStore.dismissSessionExpired();
		}
	});

	onMount(async () => {
		if (mfaEnabled) {
			await loadTrustedDevices();
		}
	});

	async function loadTrustedDevices() {
		isLoadingDevices = true;
		try {
			trustedDevices = await api.get<TrustedDevice[]>('/api/user/trusted-devices');
		} catch {
			// Non-critical — don't show error
		} finally {
			isLoadingDevices = false;
		}
	}

	async function startEnrollment() {
		isStartingEnrollment = true;
		try {
			enrollData = await api.post<MfaEnrollResponse>('/api/mfa/enroll');
			qrDataUrl = await QRCode.toDataURL(enrollData.otpAuthUri, {
				width: 200,
				margin: 2,
				color: { dark: '#000000', light: '#ffffff' }
			});
			step = 'enrolling';
		} catch (err) {
			if (err instanceof HttpError) {
				toast.error(err.body.message || 'Failed to start MFA setup');
			} else {
				toast.error('Failed to start MFA setup');
			}
		} finally {
			isStartingEnrollment = false;
		}
	}

	async function verifyEnrollment(e: SubmitEvent) {
		e.preventDefault();
		if (verifyLoading || verifyCode.length !== 6) return;

		verifyLoading = true;
		verifyError = '';
		try {
			const result = await api.post<MfaRecoveryCodesResponse>('/api/mfa/enroll/verify', {
				totpCode: verifyCode
			});
			recoveryCodes = result.recoveryCodes;
			requiresSignIn = true;
			step = 'showingCodes';
			onMfaChange?.();
		} catch (err) {
			if (err instanceof HttpError) {
				if (err.status === 429) {
					verifyError = 'Too many attempts. Please wait a moment before trying again.';
				} else if (err.status === 400) {
					verifyError = 'Invalid code. Check your authenticator app and try again.';
				} else {
					verifyError = err.body.message || 'Verification failed.';
				}
			} else {
				verifyError = 'Unable to verify. Please try again.';
			}
		} finally {
			verifyLoading = false;
		}
	}

	function handleVerifyInput(e: Event) {
		const input = e.target as HTMLInputElement;
		verifyCode = input.value.replace(/\D/g, '').slice(0, 6);
		input.value = verifyCode;
	}

	async function regenerateCodes() {
		isRegenerating = true;
		try {
			const result = await api.post<MfaRecoveryCodesResponse>('/api/mfa/recovery-codes/regenerate');
			recoveryCodes = result.recoveryCodes;
			codesConfirmed = false;
			step = 'showingCodes';
			toast.success('Recovery codes regenerated');
		} catch (err) {
			if (err instanceof HttpError) {
				toast.error(err.body.message || 'Failed to regenerate codes');
			} else {
				toast.error('Failed to regenerate recovery codes');
			}
		} finally {
			isRegenerating = false;
			showRegenerateConfirm = false;
		}
	}

	function copyCodesClipboard() {
		navigator.clipboard
			.writeText(recoveryCodes.join('\n'))
			.then(() => toast.success('Recovery codes copied to clipboard'))
			.catch(() => toast.error('Failed to copy'));
	}

	function downloadCodes() {
		const text = `Nyravio Recovery Codes\n${'='.repeat(30)}\n\nSave these codes in a safe place.\nEach code can only be used once.\n\n${recoveryCodes.join('\n')}\n`;
		const blob = new Blob([text], { type: 'text/plain' });
		const url = URL.createObjectURL(blob);
		const a = document.createElement('a');
		a.href = url;
		a.download = 'nyravio-recovery-codes.txt';
		document.body.appendChild(a);
		a.click();
		document.body.removeChild(a);
		URL.revokeObjectURL(url);
	}

	function cancelEnrollment() {
		step = 'idle';
		enrollData = null;
		qrDataUrl = '';
		verifyCode = '';
		verifyError = '';
	}

	function finishCodesDisplay() {
		step = 'idle';
		recoveryCodes = [];
		codesConfirmed = false;
		if (requiresSignIn) {
			window.location.assign('/login');
			return;
		}
		if (mfaEnabled) {
			loadTrustedDevices();
		}
	}

	async function revokeDevice(deviceId: string) {
		revokingDeviceId = deviceId;
		try {
			await api.delete(`/api/user/trusted-devices/${encodeURIComponent(deviceId)}`);
			trustedDevices = trustedDevices.filter((d) => d.id !== deviceId);
			toast.success('Device removed');
		} catch {
			toast.error('Failed to remove device');
		} finally {
			revokingDeviceId = null;
		}
	}

	async function revokeAllDevices() {
		isRevokingAllDevices = true;
		try {
			await api.delete('/api/user/trusted-devices');
			trustedDevices = [];
			toast.success('All trusted devices removed');
		} catch {
			toast.error('Failed to remove devices');
		} finally {
			isRevokingAllDevices = false;
			showRevokeAllDevicesConfirm = false;
		}
	}

	function parseDeviceName(ua: string): string {
		if (!ua) return 'Unknown device';
		if (ua.includes('Edg')) return 'Edge';
		if (ua.includes('Chrome')) return 'Chrome';
		if (ua.includes('Firefox')) return 'Firefox';
		if (ua.includes('Safari')) return 'Safari';
		return 'Browser';
	}
</script>

<div class="mfa-enrollment">
	{#if step === 'idle'}
		<div class="mfa-status">
			<div class="status-row">
				<div class="status-info">
					<span class="status-label">Status</span>
					<span class="status-value" class:status-enabled={mfaEnabled}>
						{mfaEnabled ? 'Enabled' : 'Disabled'}
					</span>
				</div>
				{#if !mfaEnabled}
					<Button
						variant="primary"
						size="sm"
						loading={isStartingEnrollment}
						onclick={startEnrollment}
					>
						Set up
					</Button>
				{/if}
			</div>
		</div>

		{#if mfaEnabled}
			<div class="mfa-actions">
				<Button
					variant="secondary"
					size="sm"
					loading={isRegenerating}
					onclick={() => (showRegenerateConfirm = true)}
				>
					Regenerate recovery codes
				</Button>
			</div>

			<!-- Trusted devices -->
			<div class="trusted-devices-section">
				<div class="devices-header">
					<div>
						<h3 class="subsection-title">Trusted devices</h3>
						<p class="subsection-desc">Devices that can skip two-factor authentication.</p>
					</div>
					{#if trustedDevices.length > 0}
						<Button
							variant="ghost"
							size="sm"
							loading={isRevokingAllDevices}
							onclick={() => (showRevokeAllDevicesConfirm = true)}
						>
							Remove all
						</Button>
					{/if}
				</div>

				{#if isLoadingDevices}
					<div class="devices-loading">
						<Spinner size="sm" />
					</div>
				{:else if trustedDevices.length === 0}
					<p class="empty-text">No trusted devices.</p>
				{:else}
					<div class="device-list">
						{#each trustedDevices as device (device.id)}
							<div class="device-row">
								<div class="device-info">
									<span class="device-name">{parseDeviceName(device.userAgent)}</span>
									<span class="device-meta">
										{device.ipAddress} &middot; Last used {formatTimestamp(
											device.lastUsedAt,
											displaySettingsStore.timestampFormat
										)}
									</span>
								</div>
								<Button
									variant="ghost"
									size="sm"
									loading={revokingDeviceId === device.id}
									onclick={() => revokeDevice(device.id)}
								>
									Remove
								</Button>
							</div>
						{/each}
					</div>
				{/if}
			</div>
		{/if}
	{:else if step === 'enrolling'}
		<div class="enroll-flow">
			<h3 class="enroll-title">Set up your authenticator</h3>
			<p class="enroll-desc">
				Scan the QR code with your authenticator app (Google Authenticator, Authy, 1Password, etc.),
				or enter the secret key manually.
			</p>

			{#if qrDataUrl}
				<div class="qr-container">
					<img src={qrDataUrl} alt="TOTP QR code" class="qr-image" />
				</div>
			{/if}

			{#if enrollData}
				<div class="secret-container">
					<span class="secret-label">Secret key</span>
					<code class="secret-value">{enrollData.secret}</code>
					<button
						type="button"
						class="copy-secret-btn"
						onclick={() => {
							navigator.clipboard
								.writeText(enrollData?.secret ?? '')
								.then(() => toast.success('Secret copied'))
								.catch(() => toast.error('Failed to copy'));
						}}
					>
						Copy
					</button>
				</div>
			{/if}

			<form onsubmit={verifyEnrollment} class="verify-form">
				<div class="field-group">
					<label for="mfa-verify-code" class="field-label">
						Enter the 6-digit code from your app
					</label>
					<input
						id="mfa-verify-code"
						type="text"
						inputmode="numeric"
						autocomplete="one-time-code"
						placeholder="000000"
						maxlength="6"
						class="totp-input"
						value={verifyCode}
						oninput={handleVerifyInput}
						disabled={verifyLoading}
					/>
				</div>

				{#if verifyError}
					<div class="verify-error" role="alert">{verifyError}</div>
				{/if}

				<div class="enroll-actions">
					<Button
						type="submit"
						variant="primary"
						size="sm"
						loading={verifyLoading}
						disabled={verifyCode.length !== 6}
					>
						Verify and enable
					</Button>
					<Button variant="ghost" size="sm" onclick={cancelEnrollment}>Cancel</Button>
				</div>
			</form>
		</div>
	{:else if step === 'showingCodes'}
		<div class="codes-display">
			<h3 class="enroll-title">Save your recovery codes</h3>
			<p class="enroll-desc">
				Save these codes in a safe place. Each code can only be used once. If you lose access to
				your authenticator app, you can use these codes to sign in.
			</p>

			<div class="codes-grid">
				{#each recoveryCodes as code, i (code)}
					<div class="code-item">
						<span class="code-number">{i + 1}.</span>
						<code class="code-value">{code}</code>
					</div>
				{/each}
			</div>

			<div class="codes-actions">
				<Button variant="secondary" size="sm" onclick={copyCodesClipboard}>Copy all</Button>
				<Button variant="secondary" size="sm" onclick={downloadCodes}>Download</Button>
			</div>

			<label class="codes-confirm-label">
				<input type="checkbox" class="codes-confirm-checkbox" bind:checked={codesConfirmed} />
				<span class="codes-confirm-text">I have saved my recovery codes</span>
			</label>

			<Button variant="primary" size="sm" disabled={!codesConfirmed} onclick={finishCodesDisplay}>
				Done
			</Button>
		</div>
	{/if}
</div>

<ConfirmDialog
	open={showRegenerateConfirm}
	title="Regenerate recovery codes"
	message="This will invalidate all your existing recovery codes and generate new ones. Make sure to save the new codes."
	confirmLabel="Regenerate"
	variant="destructive"
	onconfirm={regenerateCodes}
	oncancel={() => (showRegenerateConfirm = false)}
/>

<ConfirmDialog
	open={showRevokeAllDevicesConfirm}
	title="Remove all trusted devices"
	message="All trusted devices will be removed. You will need to enter a verification code on your next sign-in from any device."
	confirmLabel="Remove all"
	variant="destructive"
	onconfirm={revokeAllDevices}
	oncancel={() => (showRevokeAllDevicesConfirm = false)}
/>

<style>
	.mfa-enrollment {
		display: flex;
		flex-direction: column;
		gap: var(--space-6);
	}

	.mfa-status {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.status-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
	}

	.status-info {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.status-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.status-value {
		white-space: nowrap;
		font-size: var(--font-size-xs);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-full);
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
		border: 1px solid var(--color-feedback-error-border);
	}

	.status-enabled {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
		border-color: var(--color-feedback-success-border);
	}

	.mfa-actions {
		display: flex;
		gap: var(--space-2);
	}

	/* Trusted devices */
	.trusted-devices-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.devices-header {
		display: flex;
		align-items: flex-start;
		justify-content: space-between;
		gap: var(--space-3);
	}

	.subsection-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.subsection-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: var(--space-0_5) 0 0;
	}

	.devices-loading {
		display: flex;
		justify-content: center;
		padding: var(--space-4) 0;
	}

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.device-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.device-row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
		padding: var(--space-2_5) var(--space-3);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
	}

	.device-info {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		min-width: 0;
	}

	.device-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.device-meta {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	/* Enrollment flow */
	.enroll-flow {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.enroll-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0;
	}

	.enroll-desc {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		margin: 0;
		line-height: 1.5;
	}

	.qr-container {
		display: flex;
		justify-content: center;
		padding: var(--space-4);
		background: #ffffff;
		border-radius: var(--radius-md);
		border: 1px solid var(--color-border-subtle);
		width: fit-content;
		align-self: center;
	}

	.qr-image {
		width: 200px;
		height: 200px;
		display: block;
	}

	.secret-container {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2_5) var(--space-3);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
	}

	.secret-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
	}

	.secret-value {
		font-size: var(--font-size-sm);
		font-family: var(--font-mono);
		color: var(--color-text-primary);
		word-break: break-all;
		flex: 1;
	}

	.copy-secret-btn {
		background: none;
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-sm);
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		padding: var(--space-1) var(--space-2);
		cursor: pointer;
		white-space: nowrap;
	}

	.copy-secret-btn:hover {
		color: var(--color-text-primary);
		border-color: var(--color-border-focus);
	}

	.verify-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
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
		max-width: 240px;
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

	.verify-error {
		padding: var(--space-2) var(--space-3);
		border-radius: var(--radius-md);
		background-color: var(--color-feedback-error-bg);
		border: 1px solid var(--color-feedback-error-border);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.enroll-actions {
		display: flex;
		gap: var(--space-2);
	}

	/* Recovery codes display */
	.codes-display {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.codes-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(100%, max(12rem, 45%)), 1fr));
		gap: var(--space-2);
		padding: var(--space-4);
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
	}

	.code-item {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.code-number {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		min-width: var(--space-4);
		text-align: right;
	}

	.code-value {
		font-family: var(--font-mono);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.codes-actions {
		display: flex;
		gap: var(--space-2);
	}

	.codes-confirm-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		cursor: pointer;
	}

	.codes-confirm-checkbox {
		width: var(--space-4);
		height: var(--space-4);
		accent-color: var(--color-accent-base);
		cursor: pointer;
	}

	.codes-confirm-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}
	.status-row,
	.mfa-actions,
	.devices-header,
	.device-row,
	.codes-actions,
	.enroll-actions {
		flex-wrap: wrap;
	}
</style>
