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
	import RowActions from './RowActions.svelte';
	import { registerDraft } from '#lib/admin/drafts.ts';
	let baseline = $state('');
	function snapshot() {
		return JSON.stringify([
			formDisplayName,
			formProtocol,
			formEndpoint,
			formAuthStrategy,
			formAuthCredential,
			formAuthHeaderName,
			formEnabled,
			formDescription,
			formWriteActionDefault,
			formAccessGroups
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

	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	let { catalogs }: { catalogs: AdminCatalogs } = $props();
	$effect(() => {
		void catalogs.groups.ensure();
	});
	import { modalOverlay } from '#lib/components/modal-focus.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type {
		ToolServerResponse,
		ToolServerRequest,
		ToolServerProtocol,
		AuthStrategy,
		WriteActionDefault,
		HealthStatus,
		ConnectionVerifyResponse,
		ToolDiscoveryResponse
	} from '#lib/admin/types.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	let servers = $state<ToolServerResponse[]>([]);
	let loading = $state(true);
	let error = $state('');

	let showForm = $state(false);
	let editingId = $state<string | null>(null);
	let saving = $state(false);

	let formDisplayName = $state('');
	let formProtocol = $state<ToolServerProtocol>('STRUCTURED');
	let formEndpoint = $state('');
	let formAuthStrategy = $state<AuthStrategy>('NONE');
	let formAuthCredential = $state('');
	let formAuthHeaderName = $state('');
	let formEnabled = $state(true);
	let formDescription = $state('');
	let formWriteActionDefault = $state<WriteActionDefault>('REQUIRE_CONFIRMATION');
	let formAccessGroups = $state<string[]>([]);

	let deleteTargetId = $state<string | null>(null);
	let deleteTargetName = $state('');

	import { SvelteMap } from 'svelte/reactivity';
	type Diagnostics = {
		verify?: ConnectionVerifyResponse;
		discovery?: ToolDiscoveryResponse;
		verifying?: boolean;
		discovering?: boolean;
		healthChecking?: boolean;
		schemas: SvelteSet<string>;
	};
	const checks = new SvelteMap<string, Diagnostics>();
	function diagnostics(id: string) {
		let state = checks.get(id);
		if (!state) {
			const fresh = $state<Diagnostics>({ schemas: new SvelteSet<string>() });
			checks.set(id, fresh);
			state = fresh;
		}
		return state;
	}

	const original = $derived(servers.find((s) => s.id === editingId));
	const needsCredential = $derived(
		!!original?.authCredentialRedacted &&
			original.authStrategy === formAuthStrategy &&
			formAuthStrategy !== 'NONE' &&
			(original.endpoint !== formEndpoint.trim() ||
				original.protocol !== formProtocol ||
				(formAuthStrategy === 'CUSTOM_HEADER' && original.authHeaderName !== formAuthHeaderName))
	);
	const canSave = $derived(
		formDisplayName.trim().length > 0 &&
			formEndpoint.trim().length > 0 &&
			(!needsCredential || !!formAuthCredential.trim())
	);

	onMount(() => {
		loadServers();
	});

	async function loadServers() {
		loading = true;
		error = '';
		try {
			servers = await adminApi.listToolServers();
			checks.clear();
		} catch (err) {
			error = err instanceof Error ? err.message : 'Failed to load tool servers';
		} finally {
			loading = false;
		}
	}

	function resetForm() {
		formDisplayName = '';
		formProtocol = 'STRUCTURED';
		formEndpoint = '';
		formAuthStrategy = 'NONE';
		formAuthCredential = '';
		formAuthHeaderName = '';
		formEnabled = true;
		formDescription = '';
		formWriteActionDefault = 'REQUIRE_CONFIRMATION';
		formAccessGroups = [];
	}

	function openAdd() {
		resetForm();
		editingId = null;
		baseline = snapshot();
		showForm = true;
	}

	function openEdit(server: ToolServerResponse) {
		editingId = server.id;
		formDisplayName = server.displayName;
		formProtocol = server.protocol;
		formEndpoint = server.endpoint;
		formAuthStrategy = server.authStrategy;
		formAuthCredential = '';
		formAuthHeaderName = server.authHeaderName ?? '';
		formEnabled = server.enabled;
		formDescription = server.description ?? '';
		formWriteActionDefault = server.writeActionDefault;
		formAccessGroups = [...server.accessGroups];
		baseline = snapshot();
		showForm = true;
	}

	function closeForm() {
		baseline = '';
		showForm = false;
		editingId = null;
	}

	function buildRequest(): ToolServerRequest {
		const req: ToolServerRequest = {
			displayName: formDisplayName.trim(),
			protocol: formProtocol,
			endpoint: formEndpoint.trim(),
			authStrategy: formAuthStrategy,
			enabled: formEnabled,
			writeActionDefault: formWriteActionDefault
		};
		if (formAuthStrategy !== 'NONE' && formAuthCredential) {
			req.authCredential = formAuthCredential;
		}
		if (formAuthStrategy === 'CUSTOM_HEADER' && formAuthHeaderName) {
			req.authHeaderName = formAuthHeaderName;
		}
		if (formDescription.trim()) {
			req.description = formDescription.trim();
		}
		req.accessGroups = formAccessGroups;
		return req;
	}

	async function handleSave() {
		if (!canSave || saving) return;
		saving = true;
		try {
			const req = buildRequest();
			if (editingId) {
				const updated = await adminApi.updateToolServer(editingId, req);
				checks.delete(editingId);
				servers = servers.map((s) => (s.id === editingId ? updated : s));
				toast.success('Tool server updated');
			} else {
				const created = await adminApi.createToolServer(req);
				servers = [...servers, created];
				toast.success('Tool server created');
			}
			closeForm();
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save tool server');
		} finally {
			saving = false;
		}
	}

	function confirmDelete(server: ToolServerResponse) {
		deleteTargetId = server.id;
		deleteTargetName = server.displayName;
	}

	async function handleDelete() {
		if (!deleteTargetId) return;
		const id = deleteTargetId;
		deleteTargetId = null;
		try {
			await adminApi.deleteToolServer(id);
			checks.delete(id);
			servers = servers.filter((s) => s.id !== id);
			toast.success('Tool server deleted');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to delete tool server');
		}
	}

	const toggling = new SvelteSet<string>();
	async function toggleEnabled(server: ToolServerResponse) {
		if (toggling.has(server.id)) return;
		toggling.add(server.id);
		try {
			const req: ToolServerRequest = {
				displayName: server.displayName,
				protocol: server.protocol,
				endpoint: server.endpoint,
				authStrategy: server.authStrategy,
				enabled: !server.enabled,
				writeActionDefault: server.writeActionDefault
			};
			if (server.authHeaderName) req.authHeaderName = server.authHeaderName;
			if (server.description) req.description = server.description;
			if (server.accessGroups.length > 0) req.accessGroups = server.accessGroups;
			const updated = await adminApi.updateToolServer(server.id, req);
			checks.delete(server.id);
			servers = servers.map((s) => (s.id === server.id ? updated : s));
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update tool server');
		} finally {
			toggling.delete(server.id);
		}
	}
	async function handleVerify(server: ToolServerResponse) {
		const state = diagnostics(server.id);
		if (state.verifying) return;
		state.verifying = true;
		state.verify = undefined;
		try {
			const data = await adminApi.verifyToolServer(server.id);
			state.verify = data;
		} catch (err) {
			state.verify = {
				success: false,
				serverName: null,
				serverVersion: null,
				toolCount: 0,
				tools: [],
				errorMessage: err instanceof Error ? err.message : 'Verification failed',
				responseTimeMs: 0
			};
		} finally {
			state.verifying = false;
		}
	}

	async function handleDiscover(server: ToolServerResponse) {
		const state = diagnostics(server.id);
		if (state.discovering) return;
		state.discovering = true;
		state.discovery = undefined;
		state.schemas.clear();
		try {
			const data = await adminApi.discoverToolServerTools(server.id);
			state.discovery = data;
		} catch (err) {
			if (checks.get(server.id) === state && catalogs.valid())
				toast.error(err instanceof Error ? err.message : 'Tool discovery failed');
		} finally {
			state.discovering = false;
		}
	}

	async function handleHealthCheck(server: ToolServerResponse) {
		const state = diagnostics(server.id);
		if (state.healthChecking) return;
		state.healthChecking = true;
		try {
			const health = await adminApi.checkToolServerHealth(server.id);
			if (checks.get(server.id) !== state || !catalogs.valid()) return;
			servers = servers.map((s) =>
				s.id === server.id
					? { ...s, healthStatus: health.status, lastHealthCheck: health.lastChecked }
					: s
			);
			if (health.status === 'HEALTHY') {
				toast.success(`${server.displayName}: healthy (${health.responseTimeMs}ms)`);
			} else if (health.status === 'DEGRADED') {
				toast.warning(
					`${server.displayName}: degraded${health.errorMessage ? ` — ${health.errorMessage}` : ''}`
				);
			} else if (health.status === 'UNREACHABLE') {
				toast.error(
					`${server.displayName}: unreachable${health.errorMessage ? ` — ${health.errorMessage}` : ''}`
				);
			}
		} catch (err) {
			if (checks.get(server.id) === state && catalogs.valid())
				toast.error(err instanceof Error ? err.message : 'Health check failed');
		} finally {
			state.healthChecking = false;
		}
	}

	function toggleSchema(expandedSchemas: SvelteSet<string>, toolName: string) {
		if (expandedSchemas.has(toolName)) {
			expandedSchemas.delete(toolName);
		} else {
			expandedSchemas.add(toolName);
		}
	}

	function destination(endpoint: string) {
		try {
			return new URL(endpoint).origin;
		} catch {
			return 'Invalid destination';
		}
	}
	function formatSchema(raw: string | null): string {
		if (!raw) return '';
		try {
			return JSON.stringify(JSON.parse(raw), null, 2);
		} catch {
			return raw;
		}
	}

	function healthColor(status: HealthStatus): string {
		switch (status) {
			case 'HEALTHY':
				return 'var(--color-feedback-success-fg)';
			case 'DEGRADED':
				return 'var(--color-feedback-warning-fg)';
			case 'UNREACHABLE':
				return 'var(--color-feedback-error-fg)';
			default:
				return 'var(--color-text-disabled)';
		}
	}
</script>

<div class="toolservers-section">
	{#if loading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={loadServers}>Retry</Button>
		</div>
	{:else}
		<div class="section-toolbar">
			<span class="server-count">{servers.length} server{servers.length !== 1 ? 's' : ''}</span>
			<Button variant="primary" size="sm" onclick={openAdd}>Add server</Button>
		</div>

		{#if servers.length === 0}
			<p class="empty-text">No tool servers configured.</p>
		{:else}
			<div class="server-list">
				{#each servers as server (server.id)}{@const check = checks.get(server.id)}
					<div class="server-card">
						<div class="server-header">
							<div class="server-info">
								<span
									class="health-dot"
									style="background:{healthColor(server.healthStatus)}"
									title={server.healthStatus}
								></span>
								<span class="server-name">{server.displayName}</span>
								<span class="server-protocol">{server.protocol}</span>
							</div>
							<label class="toggle-label">
								<input
									type="checkbox"
									checked={server.enabled}
									disabled={toggling.has(server.id)}
									onchange={(e) => {
										e.currentTarget.checked = server.enabled;
										void toggleEnabled(server);
									}}
								/>
								<span class="toggle-text">{server.enabled ? 'Enabled' : 'Disabled'}</span>
							</label>
						</div>
						<div class="server-meta">
							<span class="meta-item">{destination(server.endpoint)}</span>
							{#if server.description}
								<span class="meta-item">{server.description}</span>
							{/if}
							<span class="meta-item"
								>Auth: {server.authStrategy}{server.authCredentialRedacted
									? ` (${server.authCredentialRedacted})`
									: ''} · Write: {server.writeActionDefault.replace(/_/g, ' ').toLowerCase()}</span
							>
							{#if server.accessGroups.length > 0}
								<span class="meta-item"
									>Groups: {server.accessGroups
										.map(
											(id) =>
												catalogs.groups.items.find((g) => g.id === id)?.name ?? 'Unavailable group'
										)
										.join(', ')}</span
								>
							{/if}
							{#if server.lastHealthCheck}
								<span class="meta-item"
									>Last check: {new Date(server.lastHealthCheck).toLocaleString()}</span
								>
							{/if}
						</div>
						<div class="server-actions">
							<RowActions edit={() => openEdit(server)}>
								<button
									type="button"
									class="action-link"
									onclick={() => handleVerify(server)}
									disabled={check?.verifying}
								>
									{check?.verifying ? 'Verifying…' : 'Verify'}
								</button>
								<button
									type="button"
									class="action-link"
									onclick={() => handleDiscover(server)}
									disabled={check?.discovering}
								>
									{check?.discovering ? 'Discovering…' : 'Discover'}
								</button>
								<button
									type="button"
									class="action-link"
									onclick={() => handleHealthCheck(server)}
									disabled={check?.healthChecking}
								>
									{check?.healthChecking ? 'Checking…' : 'Health'}
								</button>
								<button
									type="button"
									class="action-link destructive"
									onclick={() => confirmDelete(server)}>Delete</button
								>
							</RowActions>
						</div>

						{#if check?.verifying}
							<div class="inline-panel"><Spinner size="sm" /></div>
						{/if}

						{#if check?.verify}
							<div
								class="inline-panel"
								class:panel-success={check.verify.success}
								class:panel-error={!check.verify.success}
							>
								{#if check.verify.success}
									<div class="panel-header">
										<span class="panel-title">Connection verified</span>
										<span class="panel-detail">{check.verify.responseTimeMs}ms</span>
									</div>
									<div class="panel-body">
										{#if check.verify.serverName}
											<span class="meta-item"
												>Server: {check.verify.serverName}
												{check.verify.serverVersion ?? ''}</span
											>
										{/if}
										<span class="meta-item">Tools: {check.verify.toolCount}</span>
										{#if check.verify.tools.length > 0}
											<ul class="tool-list">
												{#each check.verify.tools as tool (tool.name)}
													<li>{tool.name}{tool.description ? ` — ${tool.description}` : ''}</li>
												{/each}
											</ul>
										{/if}
									</div>
								{:else}
									<div class="panel-header">
										<span class="panel-title">Verification failed</span>
									</div>
									<div class="panel-body">
										<span class="error-text">{check.verify.errorMessage}</span>
									</div>
								{/if}
								<button
									type="button"
									class="action-link dismiss-link"
									onclick={() => (diagnostics(server.id).verify = undefined)}>Dismiss</button
								>
							</div>
						{/if}

						{#if check?.discovering}
							<div class="inline-panel"><Spinner size="sm" /></div>
						{/if}

						{#if check?.discovery}
							<div class="inline-panel panel-success">
								<div class="panel-header">
									<span class="panel-title"
										>Discovered {check.discovery.tools.length} tool{check.discovery.tools.length !==
										1
											? 's'
											: ''}</span
									>
								</div>
								<div class="panel-body">
									{#each check.discovery.tools as tool (tool.name)}
										<div class="discovered-tool">
											<div class="discovered-tool-header">
												<span class="discovered-tool-name">{tool.name}</span>
												{#if tool.inputSchema}
													<button
														type="button"
														class="action-link"
														onclick={() => toggleSchema(diagnostics(server.id).schemas, tool.name)}
													>
														{check.schemas.has(tool.name) ? 'Hide schema' : 'Show schema'}
													</button>
												{/if}
											</div>
											{#if tool.description}
												<span class="meta-item">{tool.description}</span>
											{/if}
											{#if check.schemas.has(tool.name) && tool.inputSchema}
												<pre class="schema-block">{formatSchema(tool.inputSchema)}</pre>
											{/if}
										</div>
									{/each}
								</div>
								<button
									type="button"
									class="action-link dismiss-link"
									onclick={() => (diagnostics(server.id).discovery = undefined)}>Dismiss</button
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
				aria-label={editingId ? 'Edit tool server' : 'Add tool server'}
				tabindex="-1"
				use:modalOverlay={dismiss}
			>
				<div class="form-card">
					<h3 class="form-title">{editingId ? 'Edit tool server' : 'Add tool server'}</h3>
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
							<label class="form-label" for="ts-name">Display name *</label>
							<input
								id="ts-name"
								type="text"
								class="form-input"
								bind:value={formDisplayName}
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="ts-protocol">Protocol *</label>
							<select id="ts-protocol" class="form-input" bind:value={formProtocol}>
								<option value="STRUCTURED">Structured</option>
								<option value="DECLARATIVE">Declarative</option>
							</select>
						</div>
						<div class="form-row">
							<label class="form-label" for="ts-endpoint">Endpoint *</label>
							<input
								id="ts-endpoint"
								type="url"
								class="form-input"
								bind:value={formEndpoint}
								placeholder="https://tools.example.com/mcp"
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="ts-auth">Auth strategy</label>
							<select id="ts-auth" class="form-input" bind:value={formAuthStrategy}>
								<option value="NONE">None</option>
								<option value="BEARER_TOKEN">Bearer token</option>
								<option value="CUSTOM_HEADER">Custom header</option>
								<option value="CLOUD_KEY_VERSIONED">Cloud key (versioned)</option>
							</select>
						</div>
						{#if formAuthStrategy !== 'NONE'}
							<div class="form-row">
								<label class="form-label" for="ts-credential">Credential</label>
								<input
									id="ts-credential"
									autocomplete="new-password"
									type="password"
									class="form-input"
									bind:value={formAuthCredential}
									placeholder={editingId && !needsCredential ? '(unchanged if empty)' : ''}
								/>{#if needsCredential}<small
										>Enter a new credential for the changed destination.</small
									>{/if}
							</div>
						{/if}
						{#if formAuthStrategy === 'CUSTOM_HEADER'}
							<div class="form-row">
								<label class="form-label" for="ts-header-name">Header name</label>
								<input
									id="ts-header-name"
									type="text"
									class="form-input"
									bind:value={formAuthHeaderName}
									placeholder="X-API-Key"
								/>
							</div>
						{/if}
						<div class="form-row form-row-check">
							<label class="form-label">
								<input type="checkbox" bind:checked={formEnabled} />
								Enabled
							</label>
						</div>
						<div class="form-row">
							<label class="form-label" for="ts-desc">Description</label>
							<textarea id="ts-desc" class="form-textarea" bind:value={formDescription} rows={2}
							></textarea>
						</div>
						<div class="form-row">
							<label class="form-label" for="ts-write-action">Write action default</label>
							<select id="ts-write-action" class="form-input" bind:value={formWriteActionDefault}>
								<option value="REQUIRE_CONFIRMATION">Require confirmation</option>
								<option value="ALLOW">Allow</option>
								<option value="DENY">Deny</option>
							</select>
						</div>
						<div class="form-row">
							<label class="form-label" for="ts-access-groups">Access groups</label>
							<select
								id="ts-access-groups"
								class="form-input"
								multiple
								bind:value={formAccessGroups}
							>
								{#each catalogs.groups.items as group (group.id)}<option value={group.id}
										>{group.name}</option
									>{/each}
								{#each formAccessGroups.filter((id) => !catalogs.groups.items.some((g) => g.id === id)) as id (id)}<option
										value={id}>Unavailable group</option
									>{/each}
							</select>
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
								{editingId ? 'Save changes' : 'Create'}
							</Button>
						</div>
					</form>
				</div>
			</div>
		{/if}
	{/if}
</div>

<ConfirmDialog
	open={deleteTargetId !== null}
	title="Delete tool server"
	message="Are you sure you want to delete {deleteTargetName}? This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={handleDelete}
	oncancel={() => (deleteTargetId = null)}
/>

<style>
	.toolservers-section {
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

	.server-count {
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

	.server-list {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.server-card {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-3);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.server-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.server-info {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.health-dot {
		width: 8px;
		height: 8px;
		border-radius: 50%;
		flex-shrink: 0;
	}

	.server-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.server-protocol {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-sm);
	}

	.toggle-label {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		cursor: pointer;
	}

	.toggle-text {
		font-weight: var(--font-weight-medium);
	}

	.server-meta {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.meta-item {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.server-actions {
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

	.panel-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.panel-title {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.panel-detail {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.panel-body {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.error-text {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-error-fg);
	}

	.tool-list {
		margin: 0;
		padding-left: var(--space-4);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
	}

	.tool-list li {
		margin-bottom: var(--space-0_5);
	}

	.dismiss-link {
		align-self: flex-end;
	}

	.discovered-tool {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
		padding: var(--space-1) 0;
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.discovered-tool:last-child {
		border-bottom: none;
	}

	.discovered-tool-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.discovered-tool-name {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		font-family: var(--font-mono);
	}

	.schema-block {
		font-size: var(--font-size-xs);
		font-family: var(--font-mono);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-sm);
		padding: var(--space-2);
		overflow-x: auto;
		margin: var(--space-1) 0 0;
		white-space: pre;
		color: var(--color-text-secondary);
	}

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
		max-height: 80vh;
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

	.form-textarea {
		resize: vertical;
		min-height: 4rem;
	}

	.form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}
</style>
