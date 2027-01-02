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
	import TagList from './TagList.svelte';
	import ModelBrowser from './ModelBrowser.svelte';
	import RowActions from './RowActions.svelte';
	import { connectionLabel, suggested } from '#lib/admin/connection-name.ts';
	import Reassign from './Reassign.svelte';
	let alias = $state('');
	let dependency = $state<ProviderConnectionResponse>();

	import { registerDraft } from '#lib/admin/drafts.ts';
	let baseline = $state('');
	function snapshot() {
		return JSON.stringify([
			formProviderType,
			formBaseUrl,
			formCredential,
			formAuthStrategy,
			formEnabled,
			formAllowedModels,
			formTags,
			formCustomHeaders,
			formConnectSeconds,
			formReadSeconds,
			formStreamSeconds,
			alias,
			managed
		]);
	}
	const protect = registerDraft(
		() => showForm && baseline !== snapshot(),
		handleSave,
		() => saving
	);
	function dismiss() {
		void protect(closeForm);
	}

	import { integer } from '#lib/admin/numbers.ts';
	let limits = $state<{ connect: number; read: number }>();

	import ConnectionEvidence from './ConnectionEvidence.svelte';
	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	import { modalOverlay } from '#lib/components/modal-focus.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type {
		ProviderConnectionResponse,
		ProviderConnectionRequest,
		ConnectionTestResult,
		LlmProviderType,
		AuthStrategy,
		ConnectionTimeouts
	} from '#lib/admin/types.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	let { catalogs }: { catalogs: AdminCatalogs } = $props();

	const PROVIDER_LABELS: Record<LlmProviderType, string> = {
		OPENAI_COMPATIBLE: 'OpenAI Compatible',
		ANTHROPIC: 'Anthropic',
		GOOGLE: 'Google',
		LOCAL: 'Local'
	};

	const AUTH_LABELS: Record<AuthStrategy, string> = {
		BEARER_TOKEN: 'Bearer token',
		CUSTOM_HEADER: 'Custom header',
		CLOUD_KEY_VERSIONED: 'Cloud key (versioned)',
		NONE: 'None'
	};

	import { PROVIDERS } from '#lib/admin/provider-defaults.ts';
	function selectProtocol(type: LlmProviderType) {
		const defaults = PROVIDERS.find((p) => p.type === type);
		if (!defaults || formProviderType === type) return;
		formProviderType = type;
		if (editingIndex === null) {
			formAuthStrategy = defaults.authStrategy;
			formCredential = '';
			managed = false;
			formCustomHeaders = '';
		}
	}
	const bound = $derived(
		catalogs.models.items.filter(
			(m) => m.providerConnectionId === String(dependency?.connectionIndex)
		)
	);
	const providers = $derived(catalogs.providers.items);
	const loading = $derived(catalogs.providers.loading);
	const error = $derived(catalogs.providers.error);
	let showForm = $state(false);
	let editingIndex = $state<number | null>(null);
	let saving = $state(false);

	let formProviderType = $state<LlmProviderType>('OPENAI_COMPATIBLE');
	let formBaseUrl = $state('');
	let managed = $state(false);
	let formCredential = $state('');
	let formAuthStrategy = $state<AuthStrategy>('BEARER_TOKEN');
	let formEnabled = $state(true);
	let formAllowedModels = $state('');
	let formTags = $state('');
	let formCustomHeaders = $state('');
	let existingHeaderKeys = $state<string[]>([]);
	let formConnectSeconds = $state('');
	let formReadSeconds = $state('');
	let formStreamSeconds = $state('');

	let expandedGroups = new SvelteSet<string>();

	let deleteTargetIndex = $state<number | null>(null);
	let deleteTargetName = $state('');

	let testingIndex = $state<number | null>(null);
	let testResult = $state<{ index: number; data: ConnectionTestResult } | null>(null);

	const baseUrlPlaceholder = $derived(
		PROVIDERS.find((p) => p.type === formProviderType)?.baseUrl ?? 'https://api.example.com'
	);

	let allowLiterals = $state(false);
	onMount(() => {
		void adminApi
			.allowsNewLiterals()
			.then((allowed) => (allowLiterals = allowed))
			.catch(() => toast.error('Could not load the provider credential policy'));
		void catalogs.providers.ensure();
		void adminApi
			.providerLimits?.()
			.then((v) => (limits = v))
			.catch(() => {});
	});

	let probeRevision = 0;
	let probed = $state.raw<ProviderConnectionResponse>();
	$effect(() => {
		if (probed && !providers.includes(probed)) resetProbe();
	});
	let targets = $state<Record<number, string>>({});
	function resetProbe() {
		probed = undefined;
		probeRevision++;
		testingIndex = null;
		testResult = null;
	}
	function invalidateProbe(index: number) {
		if (testResult?.index === index) testResult = null;
		if (testingIndex === index) {
			probeRevision++;
			testingIndex = null;
		}
	}
	function resetForm() {
		formProviderType = 'OPENAI_COMPATIBLE';
		formBaseUrl = '';
		alias = '';
		formCredential = '';
		managed = false;
		formAuthStrategy = 'BEARER_TOKEN';
		formEnabled = true;
		formAllowedModels = '';
		formTags = '';
		formCustomHeaders = '';
		existingHeaderKeys = [];
		formConnectSeconds = '';
		formReadSeconds = '';
		formStreamSeconds = '';
	}

	function openAdd() {
		resetProbe();
		resetForm();
		editingIndex = null;
		expandedGroups.clear();
		baseline = snapshot();
		showForm = true;
	}

	function openEdit(provider: ProviderConnectionResponse) {
		resetProbe();
		editingIndex = provider.connectionIndex;
		formProviderType = provider.providerType;
		formBaseUrl = provider.baseUrl;
		alias = provider.connectionName ?? '';
		formCredential = '';
		managed = !!provider.managedCredential;
		formAuthStrategy = provider.authStrategy;
		formEnabled = provider.enabled;
		formAllowedModels = provider.allowedModels?.join(', ') ?? '';
		formTags = provider.tags?.join(', ') ?? '';
		formCustomHeaders = '';
		existingHeaderKeys = provider.customHeaders ? Object.keys(provider.customHeaders) : [];
		formConnectSeconds =
			provider.timeouts?.connectSeconds != null ? String(provider.timeouts.connectSeconds) : '';
		formReadSeconds =
			provider.timeouts?.readSeconds != null ? String(provider.timeouts.readSeconds) : '';
		formStreamSeconds =
			provider.timeouts?.streamSeconds != null ? String(provider.timeouts.streamSeconds) : '';

		expandedGroups.clear();
		if (provider.customHeaders || provider.timeouts) expandedGroups.add('advanced');

		baseline = snapshot();
		showForm = true;
	}

	function closeForm() {
		formCredential = '';
		formCustomHeaders = '';
		baseline = '';
		showForm = false;
		editingIndex = null;
	}

	function parseCommaList(val: string): string[] | undefined {
		const items = val
			.split(',')
			.map((s) => s.trim())
			.filter(Boolean);
		return items.length > 0 ? [...new Set(items)] : undefined;
	}

	function parseHeaders(val: string): Record<string, string> | undefined {
		if (!val.trim()) return undefined;
		try {
			const parsed = JSON.parse(val.trim());
			if (typeof parsed === 'object' && parsed !== null && !Array.isArray(parsed)) {
				return parsed as Record<string, string>;
			}
		} catch {
			return undefined;
		}
		return undefined;
	}

	function isValidJsonObject(val: string): boolean {
		if (!val.trim()) return true;
		try {
			const parsed = JSON.parse(val.trim());
			return typeof parsed === 'object' && parsed !== null && !Array.isArray(parsed);
		} catch {
			return false;
		}
	}

	const headersJsonError = $derived(
		formCustomHeaders.trim() && !isValidJsonObject(formCustomHeaders) ? 'Invalid JSON object' : ''
	);

	const invalidTimeout = $derived.by(() => {
		try {
			buildTimeouts();
			return false;
		} catch {
			return true;
		}
	});
	const canSave = $derived(
		!invalidTimeout &&
			formBaseUrl.trim().length > 0 &&
			!headersJsonError &&
			(allowLiterals || formAuthStrategy === 'NONE' || managed || editingIndex != null)
	);

	function buildTimeouts(): ConnectionTimeouts | undefined {
		const parse = (v: string) => (v.trim() ? integer(v) : null);
		const connectSeconds = parse(formConnectSeconds),
			readSeconds = parse(formReadSeconds),
			streamSeconds = parse(formStreamSeconds);
		if (connectSeconds === null && readSeconds === null && streamSeconds === null) return undefined;
		return { connectSeconds, readSeconds, streamSeconds };
	}

	function buildRequest(): ProviderConnectionRequest {
		const req: ProviderConnectionRequest = {
			providerType: formProviderType,
			baseUrl: formBaseUrl.trim(),
			connectionName: alias.trim(),
			authStrategy: formAuthStrategy,
			managedCredential: managed && formAuthStrategy !== 'NONE',
			enabled: formEnabled
		};
		if (formAuthStrategy !== 'NONE' && !req.managedCredential && formCredential)
			req.credential = formCredential;
		req.allowedModels = parseCommaList(formAllowedModels);
		req.tags = parseCommaList(formTags);
		req.customHeaders = req.managedCredential ? {} : parseHeaders(formCustomHeaders);
		req.timeouts = buildTimeouts();
		return req;
	}

	async function handleSave() {
		if (!canSave || saving) return;
		saving = true;
		try {
			const req = buildRequest();
			if (editingIndex != null) {
				const updated = await adminApi.updateLlmProvider(editingIndex, req);
				if (!catalogs.valid()) return;
				invalidateProbe(updated.connectionIndex);
				catalogs.saveProvider(updated);
				toast.success('Provider updated');
			} else {
				const created = await adminApi.createLlmProvider(req);
				if (!catalogs.valid()) return;
				catalogs.saveProvider(created);
				toast.success('Provider created');
			}
			closeForm();
		} catch (err) {
			if (!catalogs.valid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to save provider');
		} finally {
			saving = false;
		}
	}

	async function confirmDelete(provider: ProviderConnectionResponse) {
		await catalogs.models.load();
		if (!catalogs.valid() || catalogs.models.error) {
			toast.error('Unable to verify model dependencies');
			return;
		}
		if (
			catalogs.models.items.some((m) => m.providerConnectionId === String(provider.connectionIndex))
		) {
			dependency = provider;
			return;
		}
		dependency = undefined;
		deleteTargetIndex = provider.connectionIndex;
		deleteTargetName = connectionLabel(provider, providers);
	}

	async function handleDelete() {
		if (deleteTargetIndex == null) return;
		const index = deleteTargetIndex;
		deleteTargetIndex = null;
		try {
			await adminApi.deleteLlmProvider(index);
			if (!catalogs.valid()) return;
			invalidateProbe(index);
			catalogs.deleteProvider(index);
			toast.success('Provider deleted');
		} catch (err) {
			if (!catalogs.valid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to delete provider');
		}
	}

	const toggling = new SvelteSet<number>();
	async function toggleEnabled(provider: ProviderConnectionResponse) {
		toggling.add(provider.connectionIndex);
		try {
			const req: ProviderConnectionRequest = {
				providerType: provider.providerType,
				baseUrl: provider.baseUrl,
				authStrategy: provider.authStrategy,
				enabled: !provider.enabled
			};
			if (provider.allowedModels) req.allowedModels = provider.allowedModels;
			if (provider.tags) req.tags = provider.tags;
			if (provider.timeouts) req.timeouts = provider.timeouts;
			const updated = await adminApi.updateLlmProvider(provider.connectionIndex, req);
			if (!catalogs.valid()) return;
			invalidateProbe(updated.connectionIndex);
			catalogs.saveProvider(updated);
		} catch (err) {
			if (!catalogs.valid()) return;
			toast.error(err instanceof Error ? err.message : 'Failed to update provider');
		} finally {
			toggling.delete(provider.connectionIndex);
		}
	}

	async function handleTest(provider: ProviderConnectionResponse) {
		probed = provider;
		const revision = ++probeRevision;
		testingIndex = provider.connectionIndex;
		testResult = null;
		try {
			const data = await adminApi.testLlmProvider(
				provider.connectionIndex,
				targets[provider.connectionIndex]?.trim()
			);
			if (!catalogs.valid() || revision !== probeRevision) return;
			testResult = { index: provider.connectionIndex, data };
		} catch {
			if (!catalogs.valid()) return;
			if (revision !== probeRevision) return;
			testResult = {
				index: provider.connectionIndex,
				data: {
					success: false,
					statusCode: 0,
					responseTimeMs: 0,
					error: 'Connection test failed'
				}
			};
		} finally {
			if (revision === probeRevision) testingIndex = null;
		}
	}

	function toggleGroup(group: string) {
		if (expandedGroups.has(group)) {
			expandedGroups.delete(group);
		} else {
			expandedGroups.add(group);
		}
	}
</script>

<div class="providers-section">
	{#if loading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={() => catalogs.providers.load()}>Retry</Button>
		</div>
	{:else}
		<div class="section-toolbar">
			<span class="provider-count"
				>{providers.length} provider{providers.length !== 1 ? 's' : ''}</span
			>
			<Button variant="primary" size="sm" onclick={openAdd}>Add provider</Button>
		</div>

		{#if providers.length === 0}
			<p class="empty-text">No LLM providers configured yet.</p>
		{:else}
			<div class="provider-list">
				{#each providers as provider (provider.connectionIndex)}
					<div class="provider-card">
						<div class="provider-header">
							<div class="provider-info">
								<span class="provider-type">{PROVIDER_LABELS[provider.providerType]}</span>
								<span class="provider-url">{connectionLabel(provider, providers)}</span>
							</div>
							<label class="toggle-label">
								<input
									type="checkbox"
									checked={provider.enabled}
									disabled={toggling.has(provider.connectionIndex)}
									onchange={(event) => {
										event.currentTarget.checked = provider.enabled;
										void toggleEnabled(provider);
									}}
								/>
								<span class="toggle-text">{provider.enabled ? 'Enabled' : 'Disabled'}</span>
							</label>
						</div>
						<div class="provider-meta">
							<span class="meta-item">Auth: {AUTH_LABELS[provider.authStrategy]}</span>
							{#if provider.managedCredential}
								<span class="meta-item">Operator-managed</span>
							{:else if provider.credentialHint}
								<span class="meta-item credential-hint">{provider.credentialHint}</span>
							{/if}
							{#if provider.timeouts}
								<span class="meta-item"
									>Connect {provider.timeouts.connectSeconds ?? limits?.connect ?? 'Inherited'} · Read
									{provider.timeouts.readSeconds ?? limits?.read ?? 'Inherited'} · Stream {provider
										.timeouts.streamSeconds ?? 'inherits read'} (seconds)</span
								>
							{/if}
						</div>
						{#if provider.allowedModels && provider.allowedModels.length > 0}
							<div class="model-pills">
								{#each provider.allowedModels as model (model)}
									<span class="model-pill">{model}</span>
								{/each}
							</div>
						{/if}
						{#if provider.tags && provider.tags.length > 0}
							<div class="tag-pills">
								{#each provider.tags as tag (tag)}
									<span class="tag-pill">{tag}</span>
								{/each}
							</div>
						{/if}
						<details class="probe-target">
							<summary>Check a specific model</summary>
							<input
								class="form-input"
								aria-label="Model ID to check"
								placeholder="Leave blank to check discovery"
								value={targets[provider.connectionIndex] ?? ''}
								oninput={(e) => {
									invalidateProbe(provider.connectionIndex);
									targets[provider.connectionIndex] = e.currentTarget.value;
								}}
							/>
						</details>
						<div class="provider-actions">
							<RowActions edit={() => openEdit(provider)}>
								<button
									type="button"
									class="action-link"
									onclick={() => handleTest(provider)}
									disabled={testingIndex === provider.connectionIndex}
								>
									{testingIndex === provider.connectionIndex ? 'Testing\u2026' : 'Test connection'}
								</button>
								<button
									type="button"
									class="action-link destructive"
									onclick={() => confirmDelete(provider)}>Delete</button
								>
							</RowActions>
						</div>

						{#if testingIndex === provider.connectionIndex}
							<div class="inline-panel"><Spinner size="sm" /></div>
						{/if}

						{#if testResult?.index === provider.connectionIndex}
							<div
								class="inline-panel"
								class:panel-success={testResult.data.reason === 'OK'}
								class:panel-error={testResult.data.authentication === 'FAILED' ||
									testResult.data.protocol === 'FAILED'}
							>
								<ConnectionEvidence result={testResult.data} />
								<button
									type="button"
									class="action-link dismiss-link"
									onclick={() => (testResult = null)}>Dismiss</button
								>
							</div>
						{/if}
					</div>
				{/each}
			</div>
		{/if}

		{#if showForm}
			<div
				class="form-overlay"
				role="dialog"
				aria-modal="true"
				aria-label={editingIndex != null ? 'Edit provider' : 'Add provider'}
				tabindex="-1"
				use:modalOverlay={dismiss}
			>
				<div class="form-card">
					<h3 class="form-title">
						{editingIndex != null ? 'Edit provider' : 'Add provider'}
					</h3>
					<form
						onsubmit={(e) => {
							e.preventDefault();
							handleSave();
						}}
						inert={saving}
						class="form-body"
						novalidate
					>
						<div class="form-row">
							<label class="form-label" for="p-type">Provider type *</label>
							<select
								id="p-type"
								class="form-input"
								value={formProviderType}
								onchange={(e) => selectProtocol(e.currentTarget.value as LlmProviderType)}
							>
								<option value="OPENAI_COMPATIBLE">OpenAI Compatible</option>
								<option value="ANTHROPIC">Anthropic</option>
								<option value="GOOGLE">Google</option>
								<option value="LOCAL">Local</option>
							</select>
						</div>
						<div class="form-row">
							<label class="form-label" for="p-name">Connection name</label>
							<input
								id="p-name"
								class="form-input"
								maxlength="100"
								bind:value={alias}
								placeholder="Office GPU Server"
							/>
							<span class="form-hint"
								>Used to identify this connection in model settings. {#if !alias.trim()}Automatic: {suggested(
										formProviderType,
										formBaseUrl
									)}{/if}</span
							>
						</div>
						<div class="form-row">
							<label class="form-label" for="p-url">Base URL *</label>
							<input
								id="p-url"
								type="url"
								class="form-input"
								bind:value={formBaseUrl}
								placeholder={baseUrlPlaceholder}
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="p-auth">Auth strategy</label>
							<select id="p-auth" class="form-input" bind:value={formAuthStrategy}>
								<option value="BEARER_TOKEN">Bearer token</option>
								<option value="CUSTOM_HEADER"
									>Custom header ({formProviderType === 'GOOGLE'
										? 'Google API key or gateway key'
										: 'X-Api-Key'})</option
								>
								<option value="CLOUD_KEY_VERSIONED">Cloud key (versioned)</option>
								<option value="NONE">None</option>
							</select>
						</div>
						{#if formAuthStrategy !== 'NONE'}
							<label class="form-label"
								><input type="checkbox" bind:checked={managed} /> Use operator-managed credential</label
							>
							{#if managed}
								<p>
									Requires an operator binding for this connection and endpoint. Saving replaces any
									stored key. Custom headers will be removed.
								</p>
							{:else}
								<div class="form-row">
									<label class="form-label" for="p-credential">Credential</label>
									{#if !allowLiterals}<p class="form-hint">
											New keys are disabled. Existing keys are preserved on unrelated edits.
										</p>{/if}
									<input
										id="p-credential"
										type="password"
										class="form-input"
										bind:value={formCredential}
										disabled={!allowLiterals}
										placeholder={editingIndex != null ? '(unchanged if empty)' : 'sk-...'}
									/>
								</div>
							{/if}
						{/if}
						<div class="form-row form-row-check">
							<label class="form-label">
								<input type="checkbox" bind:checked={formEnabled} />
								Enabled
							</label>
						</div>
						<div class="form-row">
							<TagList
								id="p-models"
								label="Allowed models"
								placeholder="gpt-4o, gpt-4o-mini, o1"
								bind:value={formAllowedModels}
							/>{#if editingIndex !== null && providers.some((p) => p.connectionIndex === editingIndex && p.baseUrl === formBaseUrl && p.providerType === formProviderType && p.enabled)}
								<ModelBrowser
									index={editingIndex}
									local={formProviderType === 'LOCAL'}
									multiple
									selected={formAllowedModels}
									onpick={(id) => {
										const items = parseCommaList(formAllowedModels) ?? [];
										formAllowedModels = (
											items.includes(id) ? items.filter((v) => v !== id) : [...items, id]
										).join(', ');
									}}
									onlimit={() => {}}
								/>
							{:else}<small
									>Save and enable the connection to browse models. Enter custom IDs above.</small
								>{/if}
						</div>

						<!-- Advanced -->
						<div class="form-group">
							<button
								type="button"
								class="form-group-toggle"
								onclick={() => toggleGroup('advanced')}
								aria-expanded={expandedGroups.has('advanced')}
							>
								<span class="form-group-label">Advanced</span>
								<svg
									width="12"
									height="12"
									viewBox="0 0 24 24"
									fill="none"
									stroke="currentColor"
									stroke-width="2"
									stroke-linecap="round"
									stroke-linejoin="round"
									class="form-chevron"
									class:expanded={expandedGroups.has('advanced')}
									aria-hidden="true"
								>
									<polyline points="6 9 12 15 18 9" />
								</svg>
							</button>
							{#if expandedGroups.has('advanced')}
								<div class="form-group-fields">
									<div class="form-row">
										<TagList
											id="p-tags"
											label="Tags"
											placeholder="production, primary"
											bind:value={formTags}
										/>
									</div>
									<div class="form-row">
										<label class="form-label" for="p-headers">Custom headers</label>
										<textarea
											id="p-headers"
											class="form-textarea form-textarea-mono"
											disabled={!allowLiterals}
											bind:value={formCustomHeaders}
											rows={3}
											placeholder={'{"X-Custom": "value"}'}></textarea>
										{#if headersJsonError}
											<span class="form-error">{headersJsonError}</span>
										{:else if editingIndex != null && existingHeaderKeys.length > 0 && !formCustomHeaders.trim()}
											<span class="form-hint"
												>{existingHeaderKeys.length} existing header{existingHeaderKeys.length !== 1
													? 's'
													: ''} ({existingHeaderKeys.join(', ')}) preserved. Enter new JSON to
												replace or {'{}'} to clear all.</span
											>
										{:else}
											<span class="form-hint">JSON object of header key-value pairs</span>
										{/if}
									</div>
									<div class="form-row-triple">
										<div class="form-row">
											{#if invalidTimeout}<span role="alert"
													>Enter whole seconds from 1 to 2147483647 or leave blank to inherit.</span
												>{/if}<label class="form-label" for="p-timeout-c">Connect (s)</label>
											<input
												id="p-timeout-c"
												type="text"
												inputmode="numeric"
												class="form-input"
												bind:value={formConnectSeconds}
												placeholder={limits ? 'Inherited · ' + limits.connect : 'Inherited'}
											/>
										</div>
										<div class="form-row">
											<label class="form-label" for="p-timeout-r">Read (s)</label>
											<input
												id="p-timeout-r"
												type="text"
												inputmode="numeric"
												class="form-input"
												bind:value={formReadSeconds}
												placeholder={limits ? 'Inherited · ' + limits.read : 'Inherited'}
											/>
										</div>
										<div class="form-row">
											<label class="form-label" for="p-timeout-s">Stream (s)</label>
											<input
												id="p-timeout-s"
												type="text"
												inputmode="numeric"
												class="form-input"
												bind:value={formStreamSeconds}
												placeholder="Inherit read timeout"
											/>
										</div>
									</div>
								</div>
							{/if}
						</div>

						<div class="form-actions">
							<Button variant="secondary" size="sm" type="button" onclick={dismiss}>Cancel</Button>
							<Button
								variant="primary"
								size="sm"
								type="submit"
								disabled={!canSave}
								loading={saving}
							>
								{editingIndex != null ? 'Save changes' : 'Create'}
							</Button>
						</div>
					</form>
				</div>
			</div>
		{/if}
	{/if}
</div>

{#if dependency}
	<div
		class="dependency"
		role="dialog"
		aria-modal="true"
		aria-label="Connection dependencies"
		use:modalOverlay={() => (dependency = undefined)}
		tabindex="-1"
	>
		<div class="form-card">
			<h3>{connectionLabel(dependency, providers)}</h3>
			<p>
				Active and deleted registrations keep their connections. Reassign these models before
				deleting the connection. Disabling it makes them unavailable.
			</p>
			{#each bound as model (model.id)}<Reassign {model} {catalogs} />{/each}
			<Button size="sm" onclick={() => (dependency = undefined)}>Cancel</Button>
			{#if dependency.enabled}<Button
					size="sm"
					onclick={() => {
						if (dependency) void toggleEnabled(dependency);
						dependency = undefined;
					}}>Disable connection</Button
				>{/if}
			{#if !bound.length}<Button size="sm" onclick={() => dependency && confirmDelete(dependency)}
					>Delete provider</Button
				>{/if}
		</div>
	</div>{/if}
<ConfirmDialog
	open={deleteTargetIndex !== null}
	title="Delete provider"
	message="Are you sure you want to delete {deleteTargetName}? This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={handleDelete}
	oncancel={() => (deleteTargetIndex = null)}
/>

<style>
	.dependency {
		position: fixed;
		inset: 0;
		display: grid;
		place-items: center;
		background: var(--color-overlay);
		z-index: var(--z-modal, 1000);
	}
	.dependency .form-card {
		padding: var(--space-4);
		max-height: 85vh;
		overflow: auto;
	}

	.probe-target {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
	}
	.probe-target summary {
		cursor: pointer;
	}
	.probe-target input {
		margin-top: var(--space-2);
		max-width: 100%;
	}

	.providers-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-6) 0;
	}

	.error-state {
		text-align: center;
		padding: var(--space-4);
		color: var(--color-feedback-error-fg);
		font-size: var(--font-size-sm);
	}

	.section-toolbar {
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.provider-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
	}

	.provider-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.provider-card {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-3);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.provider-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.provider-info {
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		min-width: 0;
	}

	.provider-type {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-sm);
		white-space: nowrap;
		flex-shrink: 0;
	}

	.provider-url {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		overflow-wrap: anywhere;
	}

	.toggle-label {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		cursor: pointer;
		flex-shrink: 0;
	}

	.provider-meta {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-3);
	}

	.meta-item {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.credential-hint {
		font-family: var(--font-mono);
	}

	.model-pills,
	.tag-pills {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-1);
	}

	.model-pill {
		font-size: var(--font-size-xs);
		font-family: var(--font-mono);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		background: var(--color-accent-subtle-bg);
		color: var(--color-accent);
		line-height: 1.6;
	}

	.tag-pill {
		font-size: var(--font-size-xs);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-full);
		background: var(--color-surface-sunken);
		color: var(--color-text-secondary);
		line-height: 1.6;
	}

	.provider-actions {
		display: flex;
		gap: var(--space-3);
		padding-top: var(--space-1);
	}

	.action-link {
		border: none;
		background: none;
		font-family: var(--font-sans);
		font-size: var(--font-size-xs);
		color: var(--color-accent);
		cursor: pointer;
		padding: 0;
	}

	.action-link:hover {
		text-decoration: underline;
	}

	.action-link:disabled {
		color: var(--color-text-disabled);
		cursor: default;
		text-decoration: none;
	}

	.action-link.destructive {
		color: var(--color-interactive-destructive);
	}

	.action-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	/* --- Inline panels --- */

	.inline-panel {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-3);
		margin-top: var(--space-1);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.panel-success {
		border-color: var(--color-feedback-success-fg);
	}

	.panel-error {
		border-color: var(--color-feedback-error-fg);
	}

	.dismiss-link {
		align-self: flex-end;
	}

	/* --- Form --- */

	.form-overlay {
		position: fixed;
		inset: 0;
		z-index: var(--z-modal);
		display: flex;
		align-items: center;
		justify-content: center;
		background: var(--color-overlay);
		padding: var(--space-4);
	}

	.form-card {
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		padding: var(--space-5);
		width: 100%;
		max-width: 520px;
		max-height: 85vh;
		overflow-y: auto;
		box-shadow: var(--shadow-lg);
	}

	.form-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		margin: 0 0 var(--space-4);
	}

	.form-body {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.form-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.form-row-check {
		flex-direction: row;
		align-items: center;
		gap: var(--space-2);
	}

	.form-row-check .form-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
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

	.form-textarea-mono {
		font-family: var(--font-mono);
	}

	.form-textarea {
		resize: vertical;
		min-height: 4rem;
	}

	.form-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
	}

	.form-error {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}

	/* --- Collapsible form groups --- */

	.form-group {
		border-top: 1px solid var(--color-border-subtle);
		padding-top: var(--space-2);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.form-group-toggle {
		display: flex;
		align-items: center;
		justify-content: space-between;
		width: 100%;
		border: none;
		background: none;
		cursor: pointer;
		padding: var(--space-0_5) 0;
		text-align: left;
	}

	.form-group-toggle:hover .form-group-label {
		color: var(--color-text-secondary);
	}

	.form-group-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
		border-radius: var(--radius-sm);
	}

	.form-group-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: 0.05em;
		transition: color var(--duration-fast) var(--ease-out);
	}

	.form-chevron {
		color: var(--color-text-tertiary);
		transition: transform var(--duration-fast) var(--ease-out);
		flex-shrink: 0;
	}

	.form-chevron.expanded {
		transform: rotate(180deg);
	}

	.form-group-fields {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	@media (prefers-reduced-motion: reduce) {
		.form-chevron,
		.form-group-label {
			transition: none;
		}
	}
</style>
