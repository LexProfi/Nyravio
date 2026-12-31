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
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import { HttpError } from '#lib/api/types.ts';
	import type { SpeechToTextConfig } from '#lib/admin/types.ts';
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
		whisperModel: 'whisper-1',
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
					<p class="form-hint">
						Allow users to dictate messages via microphone. Audio is sent to the first enabled
						OpenAI-compatible connection. Use a connection that permits the transcription model.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="stt-provider">Default provider</label>
					<select id="stt-provider" class="form-input" bind:value={defaultProvider}>
						<option value="openai">OpenAI-compatible</option>
					</select>
					<p class="form-hint">Provider used for audio transcription.</p>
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
					<label class="form-label" for="stt-formats">Allowed formats</label>
					<input
						id="stt-formats"
						class="form-input"
						type="text"
						placeholder="webm, mp3, wav, m4a, ogg"
						bind:value={allowedFormatsText}
					/>
					<p class="form-hint">Comma-separated list of allowed audio file extensions.</p>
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
						placeholder="whisper-1"
						bind:value={whisperModel}
					/>
					<p class="form-hint">
						Use gpt-transcribe for OpenAI or the model ID required by your compatible provider.
					</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="stt-endpoint">Custom transcription endpoint</label>
					<input
						id="stt-endpoint"
						class="form-input"
						type="text"
						placeholder="https://your-whisper-server.example.com"
						bind:value={whisperEndpoint}
					/>
					<p class="form-hint">
						Leave empty to use the provider URL. Credentials and custom headers cannot be forwarded
						to another origin.
					</p>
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
