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
	import { sttStore } from '#lib/stt/store.svelte.ts';
	import { onMount, onDestroy } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import { HttpError } from '#lib/api/types.ts';
	import { api } from '#lib/api/client.ts';
	import type { ProviderConnectionResponse, SpeechToTextConfig } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'speech_to_text';

	const DEFAULTS: SpeechToTextConfig = {
		enabled: false,
		defaultProvider: 'openai',
		defaultLanguage: 'auto',
		maxDurationSeconds: 300,
		maxFileSizeMb: 25,
		allowedFormats: ['webm', 'mp3', 'wav', 'm4a', 'ogg', 'mp4', 'mpeg', 'mpga', 'flac'],
		whisperModel: '',
		whisperEndpoint: '',
		callTimeoutSeconds: 60
	};

	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let enabled = $state(DEFAULTS.enabled!);
	let defaultProvider = $state(DEFAULTS.defaultProvider!);
	let defaultLanguage = $state(DEFAULTS.defaultLanguage!);
	let maxDurationSeconds = $state(String(DEFAULTS.maxDurationSeconds));
	let maxFileSizeMb = $state(String(DEFAULTS.maxFileSizeMb));
	let allowedFormatsText = $state(DEFAULTS.allowedFormats!.join(', '));
	let whisperModel = $state(DEFAULTS.whisperModel!);
	let whisperEndpoint = $state(DEFAULTS.whisperEndpoint!);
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
			(p) => String(p.connectionIndex) === providerConnectionId && whisperEndpoint === p.baseUrl
		)
	);
	const official = $derived(selected && new URL(selected.baseUrl).hostname === 'api.openai.com');
	const legacy = [
		'whisper-1',
		'gpt-4o-transcribe',
		'gpt-4o-mini-transcribe',
		'gpt-4o-mini-transcribe-2025-12-15',
		'gpt-4o-transcribe-diarize'
	];
	let suggestions = $state<string[]>([]);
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
		return base.endsWith('/audio/transcriptions')
			? base
			: base + (base.endsWith('/v1') ? '' : '/v1') + '/audio/transcriptions';
	}
	function compatible(p: ProviderConnectionResponse) {
		if (!['OPENAI_COMPATIBLE', 'LOCAL'].includes(p.providerType) || p.managedCredential)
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
		whisperEndpoint = provider?.baseUrl ?? '';
		if (!whisperModel || suggestedDefault) {
			suggestedDefault = !!provider && new URL(provider.baseUrl).hostname === 'api.openai.com';
			whisperModel = suggestedDefault ? 'gpt-transcribe' : '';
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
				new Set(page.items.map((m) => m.id).filter((id) => /whisper|transcrib/i.test(id)))
			);
			discovery = suggestions.length
				? 'Suggested IDs only. Confirm transcription support with your provider.'
				: 'No transcription IDs found on this page. Enter a model ID manually.';
		} catch {
			if (!current.signal.aborted) discovery = 'Discovery unavailable. Enter a model ID manually.';
		}
	}
	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			enabled,
			defaultProvider,
			defaultLanguage,
			maxDurationSeconds: String(maxDurationSeconds),
			maxFileSizeMb: String(maxFileSizeMb),
			allowedFormatsText,
			whisperModel,
			whisperEndpoint,
			providerConnectionId,
			callTimeoutSeconds: String(callTimeoutSeconds)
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
			const entry = await adminApi.getConfig<SpeechToTextConfig>(CONFIG_KEY);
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

	function applyValues(cfg: SpeechToTextConfig, updateSnapshot = true) {
		resetDiscovery();
		suggestedDefault = false;
		providerConnectionId = cfg.providerConnectionId ?? '';
		enabled = cfg.enabled ?? DEFAULTS.enabled!;
		defaultProvider = cfg.defaultProvider ?? DEFAULTS.defaultProvider!;
		defaultLanguage = cfg.defaultLanguage ?? DEFAULTS.defaultLanguage!;
		maxDurationSeconds = String(cfg.maxDurationSeconds ?? DEFAULTS.maxDurationSeconds);
		maxFileSizeMb = String(cfg.maxFileSizeMb ?? DEFAULTS.maxFileSizeMb);
		allowedFormatsText = (cfg.allowedFormats ?? DEFAULTS.allowedFormats!).join(', ');
		whisperModel = cfg.whisperModel ?? DEFAULTS.whisperModel!;
		whisperEndpoint = cfg.whisperEndpoint ?? DEFAULTS.whisperEndpoint!;
		callTimeoutSeconds = String(cfg.callTimeoutSeconds ?? DEFAULTS.callTimeoutSeconds);
		if (updateSnapshot) {
			serverSnapshot = JSON.stringify({
				enabled,
				defaultProvider,
				defaultLanguage,
				maxDurationSeconds,
				maxFileSizeMb,
				allowedFormatsText,
				whisperModel,
				whisperEndpoint,
				providerConnectionId,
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
			if (enabled && !selected?.enabled)
				throw new Error('Choose an active transcription connection.');
			if (enabled && !whisperModel.trim()) throw new Error('Enter a transcription model.');
			if (enabled && official && !['gpt-transcribe', ...legacy].includes(whisperModel.trim()))
				throw new Error('Choose a supported OpenAI transcription model.');
			if (
				enabled &&
				selected?.allowedModels?.length &&
				!selected.allowedModels.includes(whisperModel.trim())
			)
				throw new Error('This model is not allowed on the selected connection.');
			if (!/^(auto|[a-z]{2})$/i.test(defaultLanguage.trim() || 'auto'))
				throw new Error('Use a two-letter language code or auto.');
			const formats = allowedFormatsText
				.toLowerCase()
				.split(',')
				.map((s) => s.trim())
				.filter((s) => s.length > 0);

			const value: SpeechToTextConfig = {
				enabled,
				defaultProvider: defaultProvider.trim() || DEFAULTS.defaultProvider,
				defaultLanguage: defaultLanguage.trim().toLowerCase() || DEFAULTS.defaultLanguage,
				maxDurationSeconds: integer(maxDurationSeconds, 1, 600),
				maxFileSizeMb: integer(maxFileSizeMb, 1, 100),
				allowedFormats: formats.length > 0 ? formats : DEFAULTS.allowedFormats,
				whisperModel: whisperModel.trim() || DEFAULTS.whisperModel,
				whisperEndpoint: whisperEndpoint.trim(),
				providerConnectionId,
				callTimeoutSeconds: integer(callTimeoutSeconds, 1, 300)
			};

			const entry = await adminApi.writeConfig<SpeechToTextConfig>(CONFIG_KEY, {
				expectedVersion,
				value
			});
			version = entry.version ?? 'absent';
			void sttStore.refresh();
			applyValues(entry.value);
			toast.success('Speech-to-text configuration saved');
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
						<span class="toggle-text">Speech-to-text enabled</span>
					</label>
					<p class="form-hint">Dictation uploads audio only to the connection selected below.</p>
				</div>
				<div class="form-row">
					<label class="form-label" for="stt-provider">Transcription connection</label>
					<select
						id="stt-provider"
						class="form-input"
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
					{#if selected}
						<p class="form-hint" style="overflow-wrap:anywhere">
							Audio destination · {endpoint(selected.baseUrl)}
						</p>
					{/if}
					{#if !selected?.enabled}
						<p class="form-hint">
							Dictation is unavailable until you select an active OpenAI-compatible connection and
							save.
						</p>
					{/if}
				</div>
				<div class="form-row">
					<label class="form-label" for="stt-language">Default language</label>
					<input
						id="stt-language"
						class="form-input"
						type="text"
						placeholder="auto"
						bind:value={defaultLanguage}
					/>
					<p class="form-hint">
						ISO 639-1 language code (e.g. "en", "ru", "de") or "auto" for automatic detection.
					</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Limits</h4>

				<div class="form-row-pair">
					<div class="form-row">
						<label class="form-label" for="stt-max-duration">Max duration (seconds)</label>
						<input
							id="stt-max-duration"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="600"
							bind:value={maxDurationSeconds}
						/>
						<p class="form-hint">Maximum recording duration. Default: 300 (5 minutes).</p>
					</div>

					<div class="form-row">
						<label class="form-label" for="stt-max-size">Max file size (MB)</label>
						<input
							id="stt-max-size"
							class="form-input form-input-narrow"
							type="number"
							min="1"
							max="100"
							bind:value={maxFileSizeMb}
						/>
						<p class="form-hint">Maximum uploaded audio file size. Default: 25 MB.</p>
					</div>
				</div>

				<div class="form-row">
					<ChoiceList
						label="Allowed formats"
						options={DEFAULTS.allowedFormats!}
						bind:value={allowedFormatsText}
					/>{#if !/(webm|ogg|mp4)/i.test(allowedFormatsText)}<p class="form-hint">
							Browser recording may be unavailable. Enable WebM, Ogg or MP4 for compatible browsers.
						</p>{/if}
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Provider settings</h4>

				<div class="form-row">
					<label class="form-label" for="stt-model">Transcription model</label>
					<input
						id="stt-model"
						class="form-input"
						type="text"
						placeholder={official ? 'gpt-transcribe' : 'Model ID from your server'}
						list="stt-models"
						oninput={() => (suggestedDefault = false)}
						bind:value={whisperModel}
					/>
					<datalist id="stt-models"
						>{#each official ? ['gpt-transcribe', ...legacy] : suggestions as id (id)}<option
								value={id}
							></option>{/each}</datalist
					>
					{#if official}
						{#if legacy.includes(whisperModel.trim())}<p class="form-hint">
								OpenAI retires this model on February 26, 2027. Consider gpt-transcribe.
							</p>{/if}
					{:else if selected?.enabled}
						<Button variant="secondary" size="sm" onclick={discover}>Find model IDs</Button>
						<p class="form-hint" role="status">
							{discovery || 'Use a server that supports OpenAI-compatible audio transcription.'}
						</p>
					{/if}
				</div>
				<div class="form-row">
					<label class="form-label" for="stt-timeout">Call timeout (seconds)</label>
					<input
						id="stt-timeout"
						class="form-input form-input-narrow"
						type="number"
						min="1"
						max="300"
						bind:value={callTimeoutSeconds}
					/>
					<p class="form-hint">Timeout for transcription API calls.</p>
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
