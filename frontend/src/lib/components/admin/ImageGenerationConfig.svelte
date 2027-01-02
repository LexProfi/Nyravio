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
	import { api } from '#lib/api/client.ts';
	import { onDestroy, onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import { HttpError } from '#lib/api/types.ts';
	import type { ProviderConnectionResponse, ImageGenerationConfig } from '#lib/admin/types.ts';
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
		allowedSizes: ['1024x1024', '1024x1536', '1536x1024'],
		defaultSize: '1024x1024',
		defaultQuality: 'auto',
		outputFormat: 'png',
		callTimeoutSeconds: 60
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
	let modelId = $state('');
	let destination = $state('');
	let outputFormat = $state('png');
	let callTimeoutSeconds = $state(String(DEFAULTS.callTimeoutSeconds));
	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import ChoiceList from './ChoiceList.svelte';
	let { catalogs }: { catalogs?: AdminCatalogs } = $props();
	let standalone = $state<ProviderConnectionResponse[]>([]);
	const providers = $derived((catalogs?.providers.items ?? standalone).filter(compatible));
	$effect(() => {
		void selected;
		resetDiscovery();
	});
	let providerConnectionId = $state('');
	const selected = $derived(
		providers.find(
			(p) => String(p.connectionIndex) === providerConnectionId && destination === p.baseUrl
		)
	);
	const official = $derived(selected && new URL(selected.baseUrl).hostname === 'api.openai.com');
	const supported = [
		'gpt-image-2.6-flare',
		'gpt-image-2.6-sunburst',
		'gpt-image-2.5-flare',
		'gpt-image-2.5-sunburst',
		'gpt-image-2.5-flare-2026-09-08',
		'gpt-image-2.5-sunburst-2026-09-08',
		'gpt-image-2',
		'gpt-image-2-2026-04-21'
	];
	const qualities = $derived([
		'auto',
		'low',
		'medium',
		'high',
		...(/^gpt-image-2\.[56]-/.test(modelId) ? ['xhigh', 'max'] : [])
	]);
	const allowed = $derived(selected?.allowedModels ?? []);
	let suggestions = $state<string[]>([]);
	const choices = $derived(
		[...new Set([...(official ? supported : []), ...suggestions])].filter(
			(id) => (!allowed.length || allowed.includes(id)) && (!official || supported.includes(id))
		)
	);
	let discovery = $state('');
	let request: AbortController | undefined;
	let suggestedDefault = false;
	function resetDiscovery() {
		request?.abort();
		suggestions = [];
		discovery = '';
	}
	onDestroy(resetDiscovery);
	function endpoint(url: string) {
		const base = url.replace(/\/+$/, '');
		return base + (base.endsWith('/v1') ? '' : '/v1') + '/images/generations';
	}
	function compatible(p: ProviderConnectionResponse) {
		if (
			!['OPENAI_COMPATIBLE', 'LOCAL'].includes(p.providerType) ||
			p.managedCredential ||
			['MCP_OAUTH', 'CLOUD_KEY_VERSIONED'].includes(p.authStrategy)
		)
			return false;
		try {
			const u = new URL(p.baseUrl);
			return (
				['http:', 'https:'].includes(u.protocol) &&
				!u.username &&
				!u.password &&
				!/[?#]/.test(p.baseUrl)
			);
		} catch {
			return false;
		}
	}
	function choose(id: string) {
		resetDiscovery();
		providerConnectionId = id;
		const provider = providers.find((p) => String(p.connectionIndex) === id);
		destination = provider?.baseUrl ?? '';
		if (id && (!modelId || suggestedDefault)) {
			suggestedDefault = !!provider && new URL(provider.baseUrl).hostname === 'api.openai.com';
			modelId = suggestedDefault ? 'gpt-image-2.6-flare' : '';
		}
	}
	async function discover() {
		if (!selected) return;
		resetDiscovery();
		const current = (request = new AbortController());
		discovery = 'Looking up model IDs…';
		try {
			const page = await api.get<{ status: string; items: { id: string }[] }>(
				'/api/admin/llm-providers/' + selected.connectionIndex + '/models?ollama=false',
				false,
				current.signal
			);
			if (current.signal.aborted) return;
			if (page.status !== 'OK') throw new Error();
			suggestions = Array.from(
				new Set(page.items.map((m) => m.id).filter((id) => /image|flux|diffusion/i.test(id)))
			);
			discovery = suggestions.length
				? 'Suggested IDs only. Confirm image generation support with your provider.'
				: 'No image generation IDs found on this page. Enter a model ID manually.';
		} catch {
			if (!current.signal.aborted) discovery = 'Discovery unavailable. Enter a model ID manually.';
		}
	}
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
			modelId,
			providerConnectionId,
			destination,
			outputFormat,
			callTimeoutSeconds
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
			if (catalogs) await catalogs.providers.ensure();
			else standalone = await adminApi.listLlmProviders();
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
		resetDiscovery();
		suggestedDefault = false;
		providerConnectionId = cfg.providerConnectionId ?? '';
		destination = cfg.endpoint ?? '';
		modelId = cfg.modelId ?? '';
		outputFormat = cfg.outputFormat ?? 'png';
		callTimeoutSeconds = String(cfg.callTimeoutSeconds ?? DEFAULTS.callTimeoutSeconds);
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
				modelId,
				providerConnectionId,
				destination,
				outputFormat,
				callTimeoutSeconds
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

			if (
				enabled &&
				(!selected?.enabled ||
					!modelId.trim() ||
					(official && !supported.includes(modelId.trim())) ||
					(allowed.length && !allowed.includes(modelId.trim())) ||
					/^dall-e-/i.test(modelId.trim()))
			)
				throw new Error('Choose an active connection and a supported image model.');
			if (
				enabled &&
				(!sizes.includes(defaultSize) ||
					sizes.some((x) => !DEFAULTS.allowedSizes?.includes(x)) ||
					!qualities.includes(defaultQuality) ||
					!['png', 'jpeg'].includes(outputFormat))
			)
				throw new Error('Review the allowed sizes, default size, quality and output format.');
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
				modelId: modelId.trim(),
				providerConnectionId,
				endpoint: destination,
				outputFormat,
				callTimeoutSeconds: integer(callTimeoutSeconds, 1, 300)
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
						The assistant may send a prompt to the selected provider and incur charges. No extra
						prompt rewriting call is made.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="ig-provider">Default provider</label>
					<select id="ig-provider" class="form-input" bind:value={defaultProvider}>
						<option value="openai">OpenAI Images API</option>
					</select>
				</div>
				<div class="form-row">
					<label class="form-label" for="ig-connection">Image connection</label>
					<select
						class="form-input"
						id="ig-connection"
						value={selected ? providerConnectionId : ''}
						onchange={(e) => choose(e.currentTarget.value)}
					>
						<option value="">Choose a connection</option>
						{#each providers as provider (provider.connectionIndex)}
							<option value={String(provider.connectionIndex)} disabled={!provider.enabled}
								>{provider.connectionName || new URL(provider.baseUrl).host} · #{provider.connectionIndex}{provider.enabled
									? ''
									: ' (disabled)'}</option
							>
						{/each}
					</select>{#if catalogs?.providers.error}<p role="alert">Unable to load connections.</p>
						<Button size="sm" onclick={() => catalogs?.providers.load()}>Retry connections</Button
						>{:else if providerConnectionId && !selected}<p role="alert">
							Connection changed or unavailable. Select the destination again.
						</p>{/if}
					{#if selected?.enabled}<p class="form-hint" style="overflow-wrap:anywhere">
							Prompt destination · {endpoint(selected.baseUrl)}
						</p>
					{:else}<p class="form-hint">
							Generation is unavailable until you select an active connection and save.
						</p>{/if}
				</div>
				<div class="form-row">
					<label class="form-label" for="ig-model">Image model</label>
					<input
						id="ig-model"
						class="form-input"
						list="ig-options"
						bind:value={modelId}
						oninput={(event) => {
							suggestedDefault = false;
							if (
								!/^gpt-image-2\.[56]-/.test(event.currentTarget.value) &&
								['max', 'xhigh'].includes(defaultQuality)
							)
								defaultQuality = 'auto';
						}}
						placeholder="Exact model ID"
					/>
					<datalist id="ig-options"
						>{#each choices as id (id)}<option value={id}></option>{/each}</datalist
					>
					<Button size="sm" variant="secondary" disabled={!selected?.enabled} onclick={discover}
						>Discover model IDs</Button
					>
					<p class="form-hint">
						{discovery ||
							'Discovery checks the model catalog only. It does not verify image generation or create an image.'}
					</p>
					{#if ['gpt-image-2', 'gpt-image-2-2026-04-21'].includes(modelId) && official}<p
							class="form-hint"
						>
							OpenAI plans to retire this model on February 10, 2027.
						</p>{/if}
					{#if !qualities.includes(defaultQuality) || allowedSizesText
							.split(',')
							.some((x) => !DEFAULTS.allowedSizes?.includes(x.trim()))}<p class="form-hint">
							Legacy options detected. Review image defaults before enabling generation.
						</p>{/if}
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
					<ChoiceList
						label="Allowed sizes"
						options={DEFAULTS.allowedSizes!}
						bind:value={allowedSizesText}
						onchange={(items) => {
							if (!items.includes(defaultSize)) defaultSize = items[0] ?? '';
						}}
					/>
				</div>

				<div class="form-row-triple">
					<div class="form-row">
						<label class="form-label" for="ig-default-size">Default size</label>
						<select id="ig-default-size" class="form-input" bind:value={defaultSize}>
							{#each allowedSizesText
								.split(',')
								.map((x) => x.trim())
								.filter(Boolean) as size (size)}<option value={size}>{size}</option>{/each}</select
						>
					</div>

					<div class="form-row">
						<label class="form-label" for="ig-default-quality">Default quality</label>
						<select id="ig-default-quality" class="form-input" bind:value={defaultQuality}>
							{#each qualities as quality (quality)}<option value={quality}>{quality}</option
								>{/each}
						</select>
					</div>
					<div class="form-row">
						<label class="form-label" for="ig-format">Output format</label>
						<select id="ig-format" class="form-input" bind:value={outputFormat}
							><option value="png">PNG</option><option value="jpeg">JPEG</option></select
						>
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

					<p class="form-hint">
						Up to 8 MiB per image and 16 MiB per encoded response. Large batches may exceed this
						limit. Stopping does not guarantee a refund.
					</p>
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
