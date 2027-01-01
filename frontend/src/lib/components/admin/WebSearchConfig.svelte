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
	import type { WebSearchConfig } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'web_search';

	const PROVIDERS = ['tavily', 'searxng', 'brave', 'google_cse'] as const;

	const DEFAULTS: WebSearchConfig = {
		enabled: false,
		provider: 'tavily',
		resultCount: 5,
		credential: undefined,
		selfHostedUrl: undefined,
		timeoutSeconds: 10,
		maxQueryLength: 300,
		maxContentLength: 300,
		toolModeEnabled: false
	};

	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let enabled = $state(DEFAULTS.enabled!);
	let provider = $state(DEFAULTS.provider!);
	let resultCount = $state(String(DEFAULTS.resultCount));
	let credential = $state('');
	let storedProvider = $state('');
	let hasCredential = $state(false);
	let reset = $state(false);
	const needsCredential = $derived(
		provider !== 'searxng' && (reset || !hasCredential || storedProvider !== provider)
	);

	let selfHostedUrl = $state('');
	let timeoutSeconds = $state(String(DEFAULTS.timeoutSeconds));
	let maxQueryLength = $state(String(DEFAULTS.maxQueryLength));
	let maxContentLength = $state(String(DEFAULTS.maxContentLength));
	let toolModeEnabled = $state(DEFAULTS.toolModeEnabled!);

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			enabled,
			provider,
			resultCount,
			credential,
			selfHostedUrl,
			timeoutSeconds,
			maxQueryLength,
			maxContentLength,
			toolModeEnabled
		})
	);

	const isDirty = $derived(currentSnapshot !== serverSnapshot);
	const showSelfHostedUrl = $derived(provider === 'searxng');

	onMount(() => {
		loadConfig();
	});

	async function loadConfig() {
		version = 'absent';
		loading = true;
		loadError = '';
		try {
			const entry = await adminApi.getConfig<WebSearchConfig>(CONFIG_KEY);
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

	function applyValues(cfg: WebSearchConfig, updateSnapshot = true) {
		enabled = cfg.enabled ?? DEFAULTS.enabled!;
		provider = cfg.provider ?? DEFAULTS.provider!;
		resultCount = String(cfg.resultCount ?? DEFAULTS.resultCount);
		// Stored credentials are redacted. Only an explicit replacement belongs in a write.
		credential = '';
		reset = !updateSnapshot;
		if (updateSnapshot) {
			storedProvider = provider;
			hasCredential = !!cfg.credential;
		}
		selfHostedUrl = cfg.selfHostedUrl ?? '';
		timeoutSeconds = String(cfg.timeoutSeconds ?? DEFAULTS.timeoutSeconds);
		maxQueryLength = String(cfg.maxQueryLength ?? DEFAULTS.maxQueryLength);
		maxContentLength = String(cfg.maxContentLength ?? DEFAULTS.maxContentLength);
		toolModeEnabled = cfg.toolModeEnabled ?? DEFAULTS.toolModeEnabled!;
		if (updateSnapshot) {
			serverSnapshot = JSON.stringify({
				enabled,
				provider,
				resultCount,
				credential,
				selfHostedUrl,
				timeoutSeconds,
				maxQueryLength,
				maxContentLength,
				toolModeEnabled
			});
		}
	}

	let checking = $state(false);
	async function checkProvider() {
		if (checking || isDirty || saving) return;
		checking = true;
		try {
			const result = await adminApi.checkWebSearch(version);
			if (result.success) toast.success(result.message);
			else toast.error(result.message);
		} catch {
			toast.error('Search could not be verified.');
		} finally {
			checking = false;
		}
	}

	function resetToDefaults() {
		applyValues(DEFAULTS, false);
	}

	async function handleSave(expectedVersion = version) {
		if (!isDirty || saving) return;
		saving = true;
		try {
			const credTrimmed = credential.trim();
			if (enabled && toolModeEnabled && needsCredential && !credTrimmed)
				throw new Error('Enter a new credential reference for this provider.');
			if (enabled && toolModeEnabled && showSelfHostedUrl && !selfHostedUrl.trim())
				throw new Error('Enter the SearXNG base URL.');

			const value: WebSearchConfig = {
				enabled,
				provider: provider.trim() || DEFAULTS.provider,
				resultCount: integer(resultCount, 1, 20),
				...(!showSelfHostedUrl && (credTrimmed || reset) && { credential: credTrimmed }),
				...(showSelfHostedUrl && { selfHostedUrl: selfHostedUrl.trim() }),
				timeoutSeconds: integer(timeoutSeconds, 1, 60),
				maxQueryLength: integer(maxQueryLength, 1, 1000),
				maxContentLength: integer(maxContentLength, 1, 5000),
				toolModeEnabled
			};

			const entry = await adminApi.writeConfig<WebSearchConfig>(CONFIG_KEY, {
				expectedVersion,
				value
			});
			version = entry.version ?? 'absent';
			applyValues(entry.value);
			toast.success('Web search configuration saved');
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
		<div inert={saving || checking} class="config-form">
			<div class="form-section">
				<h4 class="form-section-title">General</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={enabled} aria-describedby="ws-enabled-hint" />
						<span class="toggle-text">Web search enabled</span>
					</label>
					<p class="form-hint" id="ws-enabled-hint">
						Allow the assistant to search the web for current information. Disabled by default.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="ws-provider">Search provider</label>
					<select
						id="ws-provider"
						class="form-input"
						bind:value={provider}
						onchange={() => {
							credential = '';
						}}
						aria-describedby="ws-provider-hint"
					>
						{#each PROVIDERS as p (p)}
							<option value={p}
								>{p === 'google_cse'
									? 'Google CSE (Legacy)'
									: p === 'searxng'
										? 'SearXNG'
										: p === 'brave'
											? 'Brave Search'
											: 'Tavily'}</option
							>
						{/each}
					</select>
					<p class="form-hint" id="ws-provider-hint">
						{provider === 'google_cse'
							? 'Legacy service. Google set January 1, 2027 as the transition deadline. Choose another provider for new installations.'
							: 'Changing the provider clears its previous credential.'}
					</p>
				</div>
				{#if !showSelfHostedUrl}<div class="form-row">
						<label class="form-label" for="ws-credential">Credential</label>
						<input
							id="ws-credential"
							class="form-input"
							type="password"
							autocomplete="off"
							placeholder={provider === 'brave'
								? 'env:BRAVE_KEY'
								: provider === 'google_cse'
									? 'env:GOOGLE_SEARCH'
									: 'env:TAVILY_KEY'}
							bind:value={credential}
							aria-describedby="ws-credential-hint"
						/>
						<p class="form-hint" id="ws-credential-hint">
							Use a configured secret reference. {provider === 'google_cse'
								? 'The secret must resolve to key:cx.'
								: ''}
							{needsCredential
								? 'A new reference is required to enable search.'
								: 'Leave blank to retain the saved reference.'}
						</p>
					</div>{/if}
				{#if showSelfHostedUrl}
					<div class="form-row">
						<label class="form-label" for="ws-self-hosted-url">SearXNG instance URL</label>
						<input
							id="ws-self-hosted-url"
							class="form-input"
							type="text"
							placeholder="https://searxng.local:8080"
							bind:value={selfHostedUrl}
							aria-describedby="ws-self-hosted-url-hint"
						/>
						<p class="form-hint" id="ws-self-hosted-url-hint">
							Base URL without /search. Enable JSON in SearXNG. Private addresses require operator
							opt-in.
						</p>
					</div>
				{/if}
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Model access</h4>
				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={toolModeEnabled} aria-describedby="ws-tool-hint" />
						<span class="toggle-text">Allow model searches</span>
					</label>
					<p class="form-hint" id="ws-tool-hint">
						Models with tool support can send focused queries to this provider. Each search may
						incur charges. Messages are never forwarded automatically.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Limits</h4>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="ws-result-count">Results per query</label>
						<input
							id="ws-result-count"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="20"
							bind:value={resultCount}
							aria-describedby="ws-result-count-hint"
						/>
						<p class="form-hint" id="ws-result-count-hint">
							Maximum usable results per query. {provider === 'google_cse'
								? 'Google returns at most 10.'
								: ''}
						</p>
					</div>

					<div class="form-row">
						<label class="form-label" for="ws-timeout">Timeout (seconds)</label>
						<input
							id="ws-timeout"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="60"
							bind:value={timeoutSeconds}
							aria-describedby="ws-timeout-hint"
						/>
						<p class="form-hint" id="ws-timeout-hint">
							HTTP request timeout for search provider calls.
						</p>
					</div>
				</div>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="ws-max-query">Max query length</label>
						<input
							id="ws-max-query"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="1000"
							bind:value={maxQueryLength}
							aria-describedby="ws-max-query-hint"
						/>
						<p class="form-hint" id="ws-max-query-hint">
							Longer queries are shortened. {provider === 'brave'
								? 'Brave also limits queries to 600 characters and 75 words.'
								: ''}
						</p>
					</div>

					<div class="form-row">
						<label class="form-label" for="ws-max-content">Max content length</label>
						<input
							id="ws-max-content"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="5000"
							bind:value={maxContentLength}
							aria-describedby="ws-max-content-hint"
						/>
						<p class="form-hint" id="ws-max-content-hint">
							Truncate each result's content to this character limit.
						</p>
					</div>
				</div>
			</div>

			{#if enabled && toolModeEnabled}
				<div class="form-row">
					<Button
						variant="secondary"
						size="sm"
						onclick={checkProvider}
						disabled={isDirty || saving || checking}>Test saved provider</Button
					>
					<p class="form-hint">Sends “weather” once to the saved provider. Charges may apply.</p>
				</div>
			{/if}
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

	.form-input {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
	}

	.form-input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-input::placeholder {
		color: var(--color-text-disabled);
	}

	.form-input-narrow {
		max-width: 160px;
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
		border-top: 1px solid var(--color-border-subtle);
	}

	@media (max-width: 480px) {
		.form-row-pair {
			grid-template-columns: 1fr;
		}
	}
</style>
