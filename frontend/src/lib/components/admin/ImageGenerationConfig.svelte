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
	import ConfigHistory from './ConfigHistory.svelte';
	import { registerDraft } from '#lib/admin/drafts.ts';
	let version = $state('absent');
	registerDraft(
		() => !loading && !loadError && isDirty,
		handleSave,
		() => saving
	);

	import { integer } from '#lib/admin/numbers.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import { HttpError } from '#lib/api/types.ts';
	import type { ImageGenerationConfig } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'image_generation';

	const DEFAULTS: ImageGenerationConfig = {
		enabled: false,
		defaultProvider: 'openai',
		dailyQuotaPerTenant: 100,
		hourlyLimitPerUser: 20,
		safetyEnabled: true,
		safetyBlocklist: [],
		maxImagesPerRequest: 4,
		allowedSizes: ['1024x1024', '1024x1792', '1792x1024'],
		defaultSize: '1024x1024',
		defaultQuality: 'standard',
		defaultStyle: 'natural',
		callTimeoutSeconds: 60,
		downloadTimeoutSeconds: 30
	};

	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let enabled = $state(DEFAULTS.enabled!);
	let defaultProvider = $state(DEFAULTS.defaultProvider!);
	let dailyQuotaPerTenant = $state(String(DEFAULTS.dailyQuotaPerTenant));
	let hourlyLimitPerUser = $state(String(DEFAULTS.hourlyLimitPerUser));
	let safetyEnabled = $state(DEFAULTS.safetyEnabled!);
	let safetyBlocklistText = $state('');
	let maxImagesPerRequest = $state(String(DEFAULTS.maxImagesPerRequest));
	let allowedSizesText = $state(DEFAULTS.allowedSizes!.join(', '));
	let defaultSize = $state(DEFAULTS.defaultSize!);
	let defaultQuality = $state(DEFAULTS.defaultQuality!);
	let defaultStyle = $state(DEFAULTS.defaultStyle!);
	let callTimeoutSeconds = $state(String(DEFAULTS.callTimeoutSeconds));
	let downloadTimeoutSeconds = $state(String(DEFAULTS.downloadTimeoutSeconds));

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			enabled,
			defaultProvider,
			dailyQuotaPerTenant,
			hourlyLimitPerUser,
			safetyEnabled,
			safetyBlocklistText,
			maxImagesPerRequest,
			allowedSizesText,
			defaultSize,
			defaultQuality,
			defaultStyle,
			callTimeoutSeconds,
			downloadTimeoutSeconds
		})
	);

	const isDirty = $derived(currentSnapshot !== serverSnapshot);

	onMount(() => {
		loadConfig();
	});

	async function loadConfig() {
		version = 'absent';
		loading = true;
		loadError = '';
		try {
			const entry = await adminApi.getConfig<ImageGenerationConfig>(CONFIG_KEY);
			version = entry.version ?? 'absent';
			applyValues(entry.value);
		} catch (err: unknown) {
			if (err instanceof HttpError && err.status === 404) {
				applyValues(DEFAULTS);
			} else {
				loadError = err instanceof Error ? err.message : 'Failed to load configuration';
			}
		} finally {
			loading = false;
		}
	}

	function applyValues(cfg: ImageGenerationConfig, updateSnapshot = true) {
		enabled = cfg.enabled ?? DEFAULTS.enabled!;
		defaultProvider = cfg.defaultProvider ?? DEFAULTS.defaultProvider!;
		dailyQuotaPerTenant = String(cfg.dailyQuotaPerTenant ?? DEFAULTS.dailyQuotaPerTenant);
		hourlyLimitPerUser = String(cfg.hourlyLimitPerUser ?? DEFAULTS.hourlyLimitPerUser);
		safetyEnabled = cfg.safetyEnabled ?? DEFAULTS.safetyEnabled!;
		safetyBlocklistText = (cfg.safetyBlocklist ?? []).join('\n');
		maxImagesPerRequest = String(cfg.maxImagesPerRequest ?? DEFAULTS.maxImagesPerRequest);
		allowedSizesText = (cfg.allowedSizes ?? DEFAULTS.allowedSizes!).join(', ');
		defaultSize = cfg.defaultSize ?? DEFAULTS.defaultSize!;
		defaultQuality = cfg.defaultQuality ?? DEFAULTS.defaultQuality!;
		defaultStyle = cfg.defaultStyle ?? DEFAULTS.defaultStyle!;
		callTimeoutSeconds = String(cfg.callTimeoutSeconds ?? DEFAULTS.callTimeoutSeconds);
		downloadTimeoutSeconds = String(cfg.downloadTimeoutSeconds ?? DEFAULTS.downloadTimeoutSeconds);
		if (updateSnapshot) {
			serverSnapshot = JSON.stringify({
				enabled,
				defaultProvider,
				dailyQuotaPerTenant,
				hourlyLimitPerUser,
				safetyEnabled,
				safetyBlocklistText,
				maxImagesPerRequest,
				allowedSizesText,
				defaultSize,
				defaultQuality,
				defaultStyle,
				callTimeoutSeconds,
				downloadTimeoutSeconds
			});
		}
	}

	function resetToDefaults() {
		applyValues(DEFAULTS, false);
	}

	async function handleSave(expectedVersion = version) {
		if (!isDirty || saving) return;
		saving = true;
		try {
			const blocklist = safetyBlocklistText
				.split('\n')
				.map((s) => s.trim())
				.filter((s) => s.length > 0);
			const sizes = allowedSizesText
				.split(',')
				.map((s) => s.trim())
				.filter((s) => s.length > 0);

			const value: ImageGenerationConfig = {
				enabled,
				defaultProvider: defaultProvider.trim() || DEFAULTS.defaultProvider,
				dailyQuotaPerTenant: integer(dailyQuotaPerTenant, 0),
				hourlyLimitPerUser: integer(hourlyLimitPerUser, 0),
				safetyEnabled,
				safetyBlocklist: blocklist,
				maxImagesPerRequest: integer(maxImagesPerRequest, 1, 10),
				allowedSizes: sizes.length > 0 ? sizes : DEFAULTS.allowedSizes,
				defaultSize: defaultSize.trim() || DEFAULTS.defaultSize,
				defaultQuality: defaultQuality.trim() || DEFAULTS.defaultQuality,
				defaultStyle: defaultStyle.trim() || DEFAULTS.defaultStyle,
				callTimeoutSeconds: integer(callTimeoutSeconds, 1, 300),
				downloadTimeoutSeconds: integer(downloadTimeoutSeconds, 1, 120)
			};

			const entry = await adminApi.writeConfig<ImageGenerationConfig>(CONFIG_KEY, {
				expectedVersion,
				value
			});
			version = entry.version ?? 'absent';
			applyValues(entry.value);
			toast.success('Image generation configuration saved');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save configuration');
		} finally {
			saving = false;
		}
	}
</script>

<div class="config-panel">
	{#if loading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if loadError}
		<div class="error-state" role="alert">
			<p class="error-text">{loadError}</p>
			<Button variant="secondary" size="sm" onclick={loadConfig}>Retry</Button>
		</div>
	{:else}
		<ConfigHistory
			section={CONFIG_KEY}
			dirty={isDirty || saving}
			reload={loadConfig}
			saveReviewed={handleSave}
			{version}
		/>
		<div inert={saving} class="config-form">
			<div class="form-section">
				<h4 class="form-section-title">General</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={enabled} />
						<span class="toggle-text">Image generation enabled</span>
					</label>
					<p class="form-hint">
						Allow the assistant to generate images via the generate_image tool. Disabled by default.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="ig-provider">Default provider</label>
					<select id="ig-provider" class="form-input" bind:value={defaultProvider}>
						<option value="openai">OpenAI (DALL·E)</option>
					</select>
					<p class="form-hint">Provider used for image generation requests.</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Rate limits</h4>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="ig-daily-quota">Daily quota (tenant)</label>
						<input
							id="ig-daily-quota"
							class="form-input form-input-narrow"
							type="number"
							min="0"
							bind:value={dailyQuotaPerTenant}
						/>
						<p class="form-hint">
							Maximum images per tenant in a rolling 24-hour window. 0 = unlimited.
						</p>
					</div>

					<div class="form-row">
						<label class="form-label" for="ig-hourly-limit">Hourly limit (user)</label>
						<input
							id="ig-hourly-limit"
							class="form-input form-input-narrow"
							type="number"
							min="0"
							bind:value={hourlyLimitPerUser}
						/>
						<p class="form-hint">Maximum images per user per hour. 0 = unlimited.</p>
					</div>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Content safety</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={safetyEnabled} />
						<span class="toggle-text">Safety filter enabled</span>
					</label>
					<p class="form-hint">Check image generation prompts against the blocklist.</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="ig-blocklist">Safety blocklist</label>
					<textarea
						id="ig-blocklist"
						class="form-textarea"
						rows="5"
						maxlength="32768"
						placeholder="One blocked term per line..."
						aria-describedby="ig-blocklist-hint"
						bind:value={safetyBlocklistText}></textarea>
					<p class="form-hint" id="ig-blocklist-hint">
						Prompts containing any of these terms (case-insensitive) will be rejected. One term per
						line.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Image defaults</h4>

				<div class="form-row">
					<label class="form-label" for="ig-allowed-sizes">Allowed sizes</label>
					<input
						id="ig-allowed-sizes"
						class="form-input"
						type="text"
						placeholder="1024x1024, 1024x1792, 1792x1024"
						bind:value={allowedSizesText}
					/>
					<p class="form-hint">Comma-separated list of allowed image dimensions.</p>
				</div>

				<div class="form-row-triple">
					<div class="form-row">
						<label class="form-label" for="ig-default-size">Default size</label>
						<input
							id="ig-default-size"
							class="form-input"
							type="text"
							placeholder="1024x1024"
							bind:value={defaultSize}
						/>
					</div>

					<div class="form-row">
						<label class="form-label" for="ig-default-quality">Default quality</label>
						<select id="ig-default-quality" class="form-input" bind:value={defaultQuality}>
							<option value="standard">standard</option>
							<option value="high-definition">high-definition</option>
						</select>
					</div>

					<div class="form-row">
						<label class="form-label" for="ig-default-style">Default style</label>
						<select id="ig-default-style" class="form-input" bind:value={defaultStyle}>
							<option value="natural">natural</option>
							<option value="stylized">stylized</option>
						</select>
					</div>
				</div>

				<div class="form-row">
					<label class="form-label" for="ig-max-images">Max images per request</label>
					<input
						id="ig-max-images"
						class="form-input form-input-narrow"
						type="number"
						min="1"
						max="10"
						bind:value={maxImagesPerRequest}
					/>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Timeouts</h4>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="ig-call-timeout">Call timeout (seconds)</label>
						<input
							id="ig-call-timeout"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="300"
							bind:value={callTimeoutSeconds}
						/>
						<p class="form-hint">Timeout for image generation API calls.</p>
					</div>

					<div class="form-row">
						<label class="form-label" for="ig-download-timeout">Download timeout (seconds)</label>
						<input
							id="ig-download-timeout"
							disabled
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="120"
							bind:value={downloadTimeoutSeconds}
						/>
						<p class="form-hint">
							The current provider returns image data directly. No separate download is needed.
						</p>
					</div>
				</div>
			</div>

			<div class="form-actions">
				<Button variant="ghost" size="sm" onclick={resetToDefaults} disabled={saving}>
					Reset to defaults
				</Button>
				<Button
					variant="primary"
					size="sm"
					onclick={() => handleSave()}
					disabled={!isDirty || saving}
					loading={saving}
				>
					Save changes
				</Button>
			</div>
		</div>
	{/if}
</div>

<style>
	.config-panel {
		display: flex;
		flex-direction: column;
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-6);
	}

	.error-state {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-4);
	}

	.error-text {
		font-size: var(--font-size-sm);
		color: var(--color-feedback-error-fg);
	}

	.config-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-5);
	}

	.form-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.form-section-title {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-secondary);
		text-transform: uppercase;
		letter-spacing: 0.04em;
		margin: 0;
	}

	.form-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.form-row-toggle {
		gap: var(--space-0_5);
	}

	.form-row-pair {
		display: grid;
		gap: var(--space-3);
	}

	.form-row-triple {
		display: grid;
		gap: var(--space-3);
	}

	.form-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.form-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		line-height: 1.4;
	}

	.toggle-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		cursor: pointer;
	}

	.toggle-text {
		font-weight: var(--font-weight-medium);
	}

	.form-input,
	.form-textarea {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.form-input:focus,
	.form-textarea:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-input::placeholder,
	.form-textarea::placeholder {
		color: var(--color-text-disabled);
	}

	.form-input-narrow {
		max-width: 160px;
	}

	.form-textarea {
		resize: vertical;
		min-height: 5rem;
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
		border-top: 1px solid var(--color-border-subtle);
	}

	@media (max-width: 480px) {
		.form-row-pair,
		.form-row-triple {
			grid-template-columns: 1fr;
		}
	}
</style>
