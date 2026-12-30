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
	import UserPicker from './UserPicker.svelte';
	let stats = $state<Awaited<ReturnType<typeof adminApi.personalStats>>>();
	let records = $state<Awaited<ReturnType<typeof adminApi.personalServers>>>();
	let subject = $state(''),
		generation = 0;
	async function inspect(id?: string) {
		const request = ++generation;
		try {
			if (id) {
				const result = await adminApi.personalServers(id);
				if (request === generation) records = result;
			} else {
				const result = await adminApi.personalStats();
				if (request === generation) stats = result;
			}
		} catch {
			toast.error('This view is unavailable under the current policy.');
		}
	}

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
	import type { PersonalToolServersConfig } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	const CONFIG_KEY = 'personal-tool-servers';

	let DEFAULTS = $state<PersonalToolServersConfig>({});
	let form = $state<HTMLDivElement>();

	let loading = $state(true);
	let saving = $state(false);
	let loadError = $state('');

	let enabled = $state(false);
	let maxServersPerUser = $state('');
	let blanketApprovalRequired = $state(false);
	let persistentTrustEnabled = $state(true);
	let trustLevelsEnabled = $state(false);
	let adminAuditVisible = $state(false);
	let complianceVisible = $state(false);

	let serverSnapshot = $state('');

	const currentSnapshot = $derived(
		JSON.stringify({
			enabled,
			maxServersPerUser,
			blanketApprovalRequired,
			trustLevelsEnabled,
			persistentTrustEnabled,
			adminAuditVisible,
			complianceVisible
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
			DEFAULTS = await adminApi.personalToolDefaults();
			if (!DEFAULTS || typeof DEFAULTS.enabled !== 'boolean')
				throw new Error('Configuration defaults unavailable');
		} catch {
			loading = false;
			loadError = 'Unable to load the server defaults.';
			return;
		}
		try {
			const entry = await adminApi.getConfig<PersonalToolServersConfig>(CONFIG_KEY);
			version = entry.version ?? 'absent';
			applyValues(entry.value ?? {});
		} catch (err: unknown) {
			if (err instanceof HttpError && err.status === 404) {
				applyValues({});
			} else {
				loadError = err instanceof Error ? err.message : 'Failed to load configuration';
			}
		} finally {
			loading = false;
		}
	}

	function applyValues(cfg: PersonalToolServersConfig, updateSnapshot = true) {
		enabled = cfg.enabled ?? DEFAULTS.enabled!;
		maxServersPerUser = String(cfg.maxServersPerUser ?? DEFAULTS.maxServersPerUser);
		blanketApprovalRequired = cfg.blanketApprovalRequired ?? DEFAULTS.blanketApprovalRequired!;
		persistentTrustEnabled = cfg.persistentTrustEnabled ?? true;
		trustLevelsEnabled = cfg.trustLevelsEnabled ?? DEFAULTS.trustLevelsEnabled!;
		adminAuditVisible = cfg.adminAuditVisible ?? DEFAULTS.adminAuditVisible!;
		complianceVisible = cfg.complianceVisible ?? DEFAULTS.complianceVisible!;
		if (updateSnapshot) {
			serverSnapshot = JSON.stringify({
				enabled,
				maxServersPerUser,
				blanketApprovalRequired,
				trustLevelsEnabled,
				persistentTrustEnabled,
				adminAuditVisible,
				complianceVisible
			});
		}
	}

	function resetToDefaults() {
		applyValues({}, false);
	}

	async function handleSave(expectedVersion = version) {
		if (!isDirty || saving) return;
		if (form?.querySelector(':invalid')) {
			toast.error('Check the numeric limits.');
			return;
		}
		saving = true;
		try {
			const value: PersonalToolServersConfig = {
				enabled,
				maxServersPerUser: integer(maxServersPerUser, 1, 100),
				blanketApprovalRequired,
				trustLevelsEnabled,
				persistentTrustEnabled,
				adminAuditVisible,
				complianceVisible
			};

			const baseline = JSON.parse(serverSnapshot);
			const changes = Object.fromEntries(
				Object.entries(value).filter(([key, item]) => String(item) !== String(baseline[key]))
			);
			const entry = await adminApi.writeConfig<PersonalToolServersConfig>(CONFIG_KEY, {
				expectedVersion,
				value: changes
			});
			version = entry.version ?? 'absent';
			applyValues(entry.value ?? {});
			toast.success('Personal tool servers configuration saved');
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
		<div class="error-state">
			<p class="error-text">{loadError}</p>
			<Button variant="secondary" size="sm" onclick={loadConfig}>Retry</Button>
		</div>
	{:else}
		{#if !isDirty && adminAuditVisible}
			<Button size="sm" onclick={() => inspect()}>View statistics</Button>
			{#if stats}<p>
					{stats.totalServers} personal servers · {stats.totalTrustPreferences} trust preferences
				</p>{/if}
		{/if}
		{#if !isDirty && complianceVisible}
			<UserPicker
				onselect={(id) => {
					subject = id;
					generation++;
					records = undefined;
				}}
			/>
			<Button size="sm" disabled={!subject} onclick={() => inspect(subject)}
				>View personal servers</Button
			>
			{#if records}{#each records as server (server)}<p>
						{server.displayName} · {server.enabled ? 'Enabled' : 'Disabled'}
					</p>{:else}<p>No servers</p>{/each}{/if}
		{/if}
		<ConfigHistory
			section={CONFIG_KEY}
			dirty={isDirty || saving}
			reload={loadConfig}
			saveReviewed={handleSave}
			{version}
		/>
		<div inert={saving} class="config-form" bind:this={form}>
			<div class="form-section">
				<h4 class="form-section-title">Feature access</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={enabled} />
						<span class="toggle-text">Personal tool servers enabled</span>
					</label>
					<p class="form-hint">Allow users to register and connect their own MCP tool servers.</p>
				</div>

				<div class="form-row">
					<label class="form-label" for="pts-max-servers">Max servers per user</label>
					<input
						id="pts-max-servers"
						class="form-input form-input-narrow"
						type="number"
						required
						min="1"
						max="100"
						bind:value={maxServersPerUser}
					/>
					<p class="form-hint">Maximum number of personal tool servers each user can register.</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Trust & approval</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={blanketApprovalRequired} />
						<span class="toggle-text">Require blanket approval</span>
					</label>
					<p class="form-hint">
						Ask the user before every personal tool call, even for previously trusted tools.
						Recommended for multi-tenant deployments.
					</p>
				</div>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={trustLevelsEnabled} />
						<span class="toggle-text">Trust levels enabled</span>
					</label>
					<p class="form-hint">
						Allow users to grant temporary permission for a single conversation.
					</p>
				</div>
				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input
							type="checkbox"
							bind:checked={persistentTrustEnabled}
							disabled={!trustLevelsEnabled || blanketApprovalRequired}
						/>
						<span class="toggle-text">Allow persistent trust</span>
					</label>
					<p class="form-hint">When off, saved Always permissions cannot bypass approval.</p>
				</div>
			</div>

			<div class="form-section">
				<h4 class="form-section-title">Visibility</h4>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={adminAuditVisible} />
						<span class="toggle-text">Admin audit visibility</span>
					</label>
					<p class="form-hint">Allow administrators to see aggregate personal server statistics.</p>
				</div>

				<div class="form-row form-row-toggle">
					<label class="toggle-label">
						<input type="checkbox" bind:checked={complianceVisible} />
						<span class="toggle-text">Compliance visibility</span>
					</label>
					<p class="form-hint">
						Allow compliance officers to inspect individual server settings without credentials.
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
</style>
