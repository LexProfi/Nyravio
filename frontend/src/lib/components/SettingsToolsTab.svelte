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
	import { eventStore } from '#lib/events/store.svelte.ts';
	import { onMount, tick } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { SvelteSet } from 'svelte/reactivity';
	import { personalToolServerStore } from '#lib/personalToolServers/store.svelte.ts';
	import { startMcpOAuth } from '#lib/personalToolServers/api.ts';
	import {
		listTrustPreferences,
		trustPolicy,
		revokeTrust,
		setTrustPreference,
		revokeAllTrust
	} from '#lib/personalToolServers/approvalApi.ts';
	import type {
		PersonalToolServerResponse,
		PersonalToolServerRequest,
		ToolServerProtocol,
		AuthStrategy,
		ConnectionVerifyResponse,
		ToolDiscoveryResponse,
		ToolTrustPreference,
		TrustLevel
	} from '#lib/personalToolServers/types.ts';
	import ConversationSearchSetting from './ConversationSearchSetting.svelte';
	import Spinner from './Spinner.svelte';
	import Button from './Button.svelte';
	import ConfirmDialog from './ConfirmDialog.svelte';

	const MAX_SERVERS = 10;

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

	let deleteTargetId = $state<string | null>(null);
	let deleteTargetName = $state('');

	let togglingId = $state<string | null>(null);
	let connectingOAuthId = $state<string | null>(null);

	async function handleOAuthConnect(server: PersonalToolServerResponse) {
		if (connectingOAuthId === server.id) return;
		// Open within the user gesture to avoid browser popup blockers.
		const popup = window.open('', '_blank');
		if (popup) popup.opener = null;
		connectingOAuthId = server.id;
		try {
			const response = await startMcpOAuth(server.id);
			if (popup) {
				popup.location.href = response.authorizationUrl;
			} else {
				window.location.assign(response.authorizationUrl);
			}
			toast.info('Complete authorization in the opened window');
		} catch (error) {
			popup?.close();
			toast.error(error instanceof Error ? error.message : 'OAuth connection failed');
		} finally {
			connectingOAuthId = null;
		}
	}

	let verifyingId = $state<string | null>(null);
	let verifyResult = $state<{ serverId: string; data: ConnectionVerifyResponse } | null>(null);

	let discoveringId = $state<string | null>(null);
	let discoveryResult = $state<{ serverId: string; data: ToolDiscoveryResponse } | null>(null);
	let discoveryError = $state<{ serverId: string; message: string } | null>(null);
	let expandedSchemas = new SvelteSet<string>();

	let trustPreferences = $state<ToolTrustPreference[]>([]);
	let clearingTrust = $state(false);

	const canSave = $derived(formDisplayName.trim().length > 0 && formEndpoint.trim().length > 0);
	const atLimit = $derived(personalToolServerStore.servers.length >= MAX_SERVERS);
	let temporary = $state<string[]>([]);
	let ceiling = $state<TrustLevel>('ASK');
	const resetNotice = $derived(trustPreferences.some((pref) => pref.sessionReset));
	const permissions = $derived.by(() => {
		const names = new SvelteSet(temporary);
		for (const pref of trustPreferences) {
			if (pref.trustLevel === 'ALWAYS') names.add(pref.qualifiedToolName);
		}
		return [...names];
	});
	let refreshTimer: ReturnType<typeof setTimeout> | undefined;
	let revision = 0;

	onMount(() => {
		personalToolServerStore.loadServers();
		void loadTrustPreferences();
		window.addEventListener('focus', loadTrustPreferences);
		const unsubscribe = eventStore.subscribe('tools.policy_changed', loadTrustPreferences);
		return () => {
			unsubscribe();
			window.removeEventListener('focus', loadTrustPreferences);
			revision++;
			clearTimeout(refreshTimer);
		};
	});

	async function loadTrustPreferences() {
		const request = ++revision;
		try {
			const [prefs, policy] = await Promise.all([listTrustPreferences(), trustPolicy()]);
			if (request !== revision) return;
			trustPreferences = prefs;
			temporary = policy.temporaryTools ?? [];
			ceiling = policy.ceiling ?? 'ASK';
			clearTimeout(refreshTimer);
			if (policy.refreshAfterMs && policy.refreshAfterMs > 0)
				refreshTimer = setTimeout(loadTrustPreferences, policy.refreshAfterMs);
		} catch {
			if (request !== revision) return;
			ceiling = 'ASK';
			temporary = [];
		}
	}

	function getTrustForTool(serverName: string, toolName: string): TrustLevel {
		const qualified = `personal::${serverName}::${toolName}`;
		const pref = trustPreferences.find((p) => p.qualifiedToolName === qualified);
		return pref?.trustLevel ?? 'ASK';
	}

	async function handleTrustChange(serverName: string, toolName: string, level: TrustLevel) {
		const qualified = `personal::${serverName}::${toolName}`;
		try {
			if (level === 'ASK') await revokeTrust(qualified);
			else await setTrustPreference(qualified, level);
			await loadTrustPreferences();
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update trust level');
		}
	}

	async function handleClearAllTrust() {
		clearingTrust = true;
		try {
			await revokeAllTrust();
			revision++;
			clearTimeout(refreshTimer);
			temporary = [];
			trustPreferences = [];
			toast.success('All trust preferences cleared');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to clear trust preferences');
		} finally {
			clearingTrust = false;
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
	}

	function openAdd() {
		resetForm();
		editingId = null;
		showForm = true;
		focusFirstInput();
	}

	function openEdit(server: PersonalToolServerResponse) {
		editingId = server.id;
		formDisplayName = server.displayName;
		formProtocol = server.protocol;
		formEndpoint = server.endpoint;
		formAuthStrategy = server.authStrategy;
		formAuthCredential = '';
		formAuthHeaderName = server.authHeaderName ?? '';
		formEnabled = server.enabled;
		formDescription = server.description ?? '';
		showForm = true;
		focusFirstInput();
	}

	async function focusFirstInput() {
		await tick();
		const input = document.getElementById('pts-name');
		input?.focus();
	}

	function closeForm() {
		showForm = false;
		editingId = null;
	}

	function buildRequest(): PersonalToolServerRequest {
		const req: PersonalToolServerRequest = {
			displayName: formDisplayName.trim(),
			protocol: formProtocol,
			endpoint: formEndpoint.trim(),
			authStrategy: formAuthStrategy,
			enabled: formEnabled
		};
		if (formAuthStrategy !== 'NONE' && formAuthStrategy !== 'MCP_OAUTH' && formAuthCredential) {
			req.authCredential = formAuthCredential;
		}
		if (formAuthStrategy === 'CUSTOM_HEADER' && formAuthHeaderName) {
			req.authHeaderName = formAuthHeaderName;
		}
		if (formDescription.trim()) {
			req.description = formDescription.trim();
		}
		return req;
	}

	async function handleSave() {
		if (!canSave || saving) return;
		saving = true;
		try {
			const req = buildRequest();
			if (editingId) {
				await personalToolServerStore.updateServer(editingId, req);
				toast.success('Tool server updated');
			} else {
				await personalToolServerStore.createServer(req);
				toast.success('Tool server added');
			}
			closeForm();
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save tool server');
		} finally {
			saving = false;
		}
	}

	function confirmDelete(server: PersonalToolServerResponse) {
		deleteTargetId = server.id;
		deleteTargetName = server.displayName;
	}

	async function handleDelete() {
		if (!deleteTargetId) return;
		const id = deleteTargetId;
		deleteTargetId = null;
		try {
			await personalToolServerStore.deleteServer(id);
			toast.success('Tool server removed');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to delete tool server');
		}
	}

	async function toggleEnabled(server: PersonalToolServerResponse) {
		if (togglingId === server.id) return;
		togglingId = server.id;
		try {
			const req: PersonalToolServerRequest = {
				displayName: server.displayName,
				protocol: server.protocol,
				endpoint: server.endpoint,
				authStrategy: server.authStrategy,
				enabled: !server.enabled
			};
			if (server.authHeaderName != null) req.authHeaderName = server.authHeaderName;
			if (server.description != null) req.description = server.description;
			await personalToolServerStore.updateServer(server.id, req);
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update tool server');
		} finally {
			togglingId = null;
		}
	}

	async function handleVerify(server: PersonalToolServerResponse) {
		verifyingId = server.id;
		verifyResult = null;
		try {
			const data = await personalToolServerStore.verifyServer(server.id);
			verifyResult = { serverId: server.id, data };
		} catch (err) {
			verifyResult = {
				serverId: server.id,
				data: {
					success: false,
					serverName: null,
					serverVersion: null,
					toolCount: 0,
					tools: [],
					errorMessage: err instanceof Error ? err.message : 'Verification failed',
					responseTimeMs: 0
				}
			};
		} finally {
			verifyingId = null;
		}
	}

	async function handleDiscover(server: PersonalToolServerResponse) {
		discoveringId = server.id;
		discoveryResult = null;
		discoveryError = null;
		expandedSchemas.clear();
		try {
			const data = await personalToolServerStore.discoverTools(server.id);
			discoveryResult = { serverId: server.id, data };
		} catch (err) {
			discoveryError = {
				serverId: server.id,
				message: err instanceof Error ? err.message : 'Tool discovery failed'
			};
		} finally {
			discoveringId = null;
		}
	}

	function toggleSchema(toolName: string) {
		if (expandedSchemas.has(toolName)) {
			expandedSchemas.delete(toolName);
		} else {
			expandedSchemas.add(toolName);
		}
	}

	function handleFormKeydown(e: KeyboardEvent) {
		if (e.key === 'Escape') {
			e.preventDefault();
			closeForm();
		}
	}

	function handleOverlayClick(e: MouseEvent) {
		if (e.target === e.currentTarget) {
			closeForm();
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
</script>

<div class="tools-tab">
	<ConversationSearchSetting />
	<div class="tools-intro">
		<h2>Personal tool servers</h2>
		<p class="intro-text">
			Connect your own tool servers to extend the AI with custom integrations. Personal servers are
			private to your account.
		</p>
	</div>

	{#if personalToolServerStore.isLoading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if personalToolServerStore.error}
		<div class="error-state">
			<p>{personalToolServerStore.error}</p>
			<Button variant="secondary" size="sm" onclick={() => personalToolServerStore.loadServers()}
				>Retry</Button
			>
		</div>
	{:else}
		<div class="section-toolbar">
			<span class="server-count">
				{personalToolServerStore.servers.length} / {MAX_SERVERS} server{personalToolServerStore
					.servers.length !== 1
					? 's'
					: ''}
			</span>
			{#if personalToolServerStore.servers.length}<Button
					variant="primary"
					size="sm"
					onclick={openAdd}
					disabled={atLimit}>Add server</Button
				>{/if}
		</div>

		{#if personalToolServerStore.servers.length === 0}
			<div class="empty-state">
				<svg
					width="28"
					height="28"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="1.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
					class="empty-icon"
				>
					<rect x="2" y="2" width="20" height="8" rx="2" ry="2" />
					<rect x="2" y="14" width="20" height="8" rx="2" ry="2" />
					<line x1="6" y1="6" x2="6.01" y2="6" />
					<line x1="6" y1="18" x2="6.01" y2="18" />
				</svg>
				<p class="empty-title">No personal tool servers</p>
				<p class="empty-desc">Add a server to connect custom tools to your AI conversations.</p>
				<Button variant="primary" size="sm" onclick={openAdd}>Add your first server</Button>
			</div>
		{:else}
			<div class="server-list">
				{#each personalToolServerStore.servers as server (server.id)}
					<div class="server-card">
						<div class="server-header">
							<div class="server-info">
								<span class="server-name">{server.displayName}</span>
								<span class="server-protocol">{server.protocol}</span>
								{#if !server.enabled}
									<span class="server-disabled-badge">Disabled</span>
								{/if}
							</div>
							<label class="toggle-label">
								<input
									type="checkbox"
									checked={server.enabled}
									onchange={() => toggleEnabled(server)}
									disabled={togglingId === server.id}
								/>
								<span class="sr-only"
									>{server.enabled ? 'Disable' : 'Enable'} {server.displayName}</span
								>
							</label>
						</div>
						<div class="server-meta">
							<span class="meta-endpoint">{server.endpoint}</span>
							{#if server.description}
								<span class="meta-item">{server.description}</span>
							{/if}
							<span class="meta-item">
								Auth: {server.authStrategy === 'NONE'
									? 'None'
									: server.authStrategy === 'BEARER_TOKEN'
										? 'Bearer token'
										: server.authStrategy === 'MCP_OAUTH'
											? 'OAuth 2.1'
											: 'Custom header'}
								{#if server.authCredentialRedacted}
									({server.authCredentialRedacted})
								{/if}
							</span>
						</div>
						<div class="server-actions">
							{#if server.authStrategy === 'MCP_OAUTH' && server.enabled}
								<button
									type="button"
									class="action-link"
									onclick={() => handleOAuthConnect(server)}
									disabled={connectingOAuthId === server.id}
									aria-label="Connect OAuth for {server.displayName}"
								>
									{connectingOAuthId === server.id ? 'Connecting…' : 'Connect OAuth'}
								</button>
							{/if}
							<button
								type="button"
								class="action-link"
								onclick={() => openEdit(server)}
								aria-label="Edit {server.displayName}">Edit</button
							>
							<button
								type="button"
								class="action-link"
								onclick={() => handleVerify(server)}
								disabled={verifyingId === server.id}
								aria-label="Verify {server.displayName}"
							>
								{verifyingId === server.id ? 'Verifying…' : 'Verify'}
							</button>
							<button
								type="button"
								class="action-link"
								onclick={() => handleDiscover(server)}
								disabled={discoveringId === server.id}
								aria-label="Discover tools from {server.displayName}"
							>
								{discoveringId === server.id ? 'Discovering…' : 'Discover tools'}
							</button>
							<button
								type="button"
								class="action-link destructive"
								onclick={() => confirmDelete(server)}
								aria-label="Delete {server.displayName}">Delete</button
							>
						</div>

						{#if verifyingId === server.id}
							<div class="inline-panel"><Spinner size="sm" /></div>
						{/if}

						{#if verifyResult?.serverId === server.id}
							<div
								class="inline-panel"
								class:panel-success={verifyResult.data.success}
								class:panel-error={!verifyResult.data.success}
							>
								{#if verifyResult.data.success}
									<div class="panel-header">
										<span class="panel-title">Connection verified</span>
										<span class="panel-detail">{verifyResult.data.responseTimeMs}ms</span>
									</div>
									<div class="panel-body">
										{#if verifyResult.data.serverName}
											<span class="meta-item"
												>Server: {verifyResult.data.serverName}
												{verifyResult.data.serverVersion ?? ''}</span
											>
										{/if}
										<span class="meta-item">Tools: {verifyResult.data.toolCount}</span>
										{#if verifyResult.data.tools.length > 0}
											<ul class="tool-list">
												{#each verifyResult.data.tools as tool (tool.name)}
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
										<span class="error-text">{verifyResult.data.errorMessage}</span>
									</div>
								{/if}
								<button
									type="button"
									class="action-link dismiss-link"
									onclick={() => (verifyResult = null)}>Dismiss</button
								>
							</div>
						{/if}

						{#if discoveringId === server.id}
							<div class="inline-panel"><Spinner size="sm" /></div>
						{/if}

						{#if discoveryResult?.serverId === server.id}
							<div class="inline-panel panel-success">
								<div class="panel-header">
									<span class="panel-title"
										>Discovered {discoveryResult.data.tools.length} tool{discoveryResult.data.tools
											.length !== 1
											? 's'
											: ''}</span
									>
								</div>
								<div class="panel-body">
									{#each discoveryResult.data.tools as tool (tool.name)}
										{@const serverDisplayName =
											personalToolServerStore.servers.find(
												(s) => s.id === discoveryResult!.serverId
											)?.displayName ?? ''}
										<div class="discovered-tool">
											<div class="discovered-tool-header">
												<span class="discovered-tool-name">{tool.name}</span>
												{#if tool.inputSchema}
													<button
														type="button"
														class="action-link"
														onclick={() => toggleSchema(tool.name)}
													>
														{expandedSchemas.has(tool.name) ? 'Hide schema' : 'Show schema'}
													</button>
												{/if}
											</div>
											{#if tool.description}
												<span class="meta-item">{tool.description}</span>
											{/if}
											<div class="trust-row">
												<span class="trust-row-label">Saved preference:</span>
												<select
													class="trust-select"
													value={getTrustForTool(serverDisplayName, tool.name)}
													onchange={(e) =>
														handleTrustChange(
															serverDisplayName,
															tool.name,
															(e.currentTarget as HTMLSelectElement).value as TrustLevel
														)}
												>
													<option value="ASK">Ask every time</option>
													{#if ceiling === 'ALWAYS' || getTrustForTool(serverDisplayName, tool.name) === 'ALWAYS'}
														<option value="ALWAYS" disabled={ceiling !== 'ALWAYS'}
															>{ceiling === 'ALWAYS'
																? 'Always allow'
																: 'Always (restricted)'}</option
														>{/if}
												</select>
											</div>
											{#if expandedSchemas.has(tool.name) && tool.inputSchema}
												<pre class="schema-block">{formatSchema(tool.inputSchema)}</pre>
											{/if}
										</div>
									{/each}
								</div>
								<button
									type="button"
									class="action-link dismiss-link"
									onclick={() => (discoveryResult = null)}>Dismiss</button
								>
							</div>
						{/if}

						{#if discoveryError?.serverId === server.id}
							<div class="inline-panel panel-error">
								<div class="panel-header">
									<span class="panel-title">Discovery failed</span>
								</div>
								<div class="panel-body">
									<span class="error-text">{discoveryError.message}</span>
								</div>
								<button
									type="button"
									class="action-link dismiss-link"
									onclick={() => (discoveryError = null)}>Dismiss</button
								>
							</div>
						{/if}
					</div>
				{/each}
			</div>
		{/if}

		{#if permissions.length || resetNotice}
			<div class="trust-section">
				<div class="trust-section-header">
					<span class="trust-section-title">Trust preferences</span>
					<span class="trust-section-count"
						>{permissions.length} tool{permissions.length !== 1 ? 's' : ''} with permissions</span
					>
				</div>
				<p class="trust-section-desc">
					Required approvals still apply. Revoking permission affects future calls.
				</p>
				{#if resetNotice}
					<p>
						Previous per-conversation preferences were reset to Ask. Approve a new conversation when
						prompted.
					</p>
				{/if}
				{#each permissions as name (name)}
					{@const always = trustPreferences.some(
						(pref) => pref.qualifiedToolName === name && pref.trustLevel === 'ALWAYS'
					)}
					<p>
						{name} · {temporary.includes(name)
							? always
								? 'Conversation and persistent'
								: 'Conversation only'
							: 'Persistent'}
					</p>
					<Button
						variant="secondary"
						size="sm"
						onclick={async () => {
							try {
								await revokeTrust(name);
								await loadTrustPreferences();
							} catch {
								toast.error('Could not revoke permission');
							}
						}}>Revoke all permissions for {name}</Button
					>
				{/each}
				<p>Clear temporary and persistent permissions for all tools.</p>
				<Button variant="secondary" size="sm" onclick={handleClearAllTrust} loading={clearingTrust}>
					Clear all trust preferences
				</Button>
			</div>
		{/if}

		{#if showForm}
			<!-- svelte-ignore a11y_no_static_element_interactions -->
			<div class="form-overlay" onkeydown={handleFormKeydown} onclick={handleOverlayClick}>
				<div class="form-card" role="dialog" aria-modal="true" aria-labelledby="pts-dialog-title">
					<h3 class="form-title" id="pts-dialog-title">
						{editingId ? 'Edit tool server' : 'Add tool server'}
					</h3>
					<form
						onsubmit={(e) => {
							e.preventDefault();
							handleSave();
						}}
						class="form-body"
						novalidate
					>
						<div class="form-row">
							<label class="form-label" for="pts-name">Display name *</label>
							<input
								id="pts-name"
								type="text"
								class="form-input"
								bind:value={formDisplayName}
								maxlength={100}
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="pts-protocol">Protocol *</label>
							<select
								id="pts-protocol"
								class="form-input"
								bind:value={formProtocol}
								disabled={editingId !== null}
							>
								<option value="STRUCTURED">Structured (MCP)</option>
								<option value="DECLARATIVE">Declarative (OpenAPI)</option>
							</select>
							{#if editingId}
								<span class="form-hint">Protocol cannot be changed after creation</span>
							{/if}
						</div>
						<div class="form-row">
							<label class="form-label" for="pts-endpoint">Endpoint *</label>
							<input
								id="pts-endpoint"
								type="url"
								class="form-input"
								bind:value={formEndpoint}
								placeholder="https://tools.example.com/mcp"
								required
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="pts-auth">Authentication</label>
							<select id="pts-auth" class="form-input" bind:value={formAuthStrategy}>
								<option value="NONE">None</option>
								<option value="BEARER_TOKEN">Bearer token</option>
								<option value="CUSTOM_HEADER">Custom header</option>
								<option value="MCP_OAUTH">OAuth 2.1 (authorize after saving)</option>
							</select>
						</div>
						{#if formAuthStrategy !== 'NONE' && formAuthStrategy !== 'MCP_OAUTH'}
							<div class="form-row">
								<label class="form-label" for="pts-credential">Credential</label>
								<input
									id="pts-credential"
									type="password"
									class="form-input"
									bind:value={formAuthCredential}
									placeholder={editingId ? '(unchanged if empty)' : ''}
								/>
							</div>
						{/if}
						{#if formAuthStrategy === 'CUSTOM_HEADER'}
							<div class="form-row">
								<label class="form-label" for="pts-header-name">Header name</label>
								<input
									id="pts-header-name"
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
							<label class="form-label" for="pts-desc">Description</label>
							<textarea
								id="pts-desc"
								class="form-textarea"
								bind:value={formDescription}
								rows={2}
								maxlength={500}></textarea>
						</div>

						<div class="form-actions">
							<Button variant="secondary" size="sm" onclick={closeForm}>Cancel</Button>
							<Button
								variant="primary"
								size="sm"
								type="submit"
								disabled={!canSave}
								loading={saving}
							>
								{editingId ? 'Save changes' : 'Add server'}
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
	title="Remove tool server"
	message="Are you sure you want to remove {deleteTargetName}? This will disconnect it from your conversations."
	confirmLabel="Remove"
	variant="destructive"
	onconfirm={handleDelete}
	oncancel={() => (deleteTargetId = null)}
/>

<style>
	.tools-tab {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.tools-intro {
		border-top: 1px solid var(--color-border-subtle);
		padding-top: var(--space-4);
	}
	.tools-intro h2 {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-semibold);
		margin-bottom: var(--space-1);
	}
	.intro-text {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
		line-height: 1.5;
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-6) 0;
	}

	.error-state {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: var(--space-2);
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

	.empty-state {
		display: flex;
		flex-direction: column;
		align-items: center;
		padding: var(--space-4) 0;
		gap: var(--space-2);
	}

	.empty-icon {
		color: var(--color-text-disabled);
	}

	.empty-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
		margin: 0;
	}

	.empty-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0 0 var(--space-2);
		text-align: center;
		max-width: 300px;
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
		overflow: hidden;
	}

	.server-header {
		gap: var(--space-2);
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.server-info {
		flex-wrap: wrap;
		display: flex;
		align-items: center;
		gap: var(--space-2);
		min-width: 0;
	}

	.server-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		overflow-wrap: anywhere;
	}

	.server-protocol {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		background: var(--color-surface-sunken);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-sm);
		flex-shrink: 0;
	}

	.server-disabled-badge {
		font-size: var(--font-size-xs);
		color: var(--color-feedback-warning-fg);
		background: var(--color-feedback-warning-bg);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-sm);
		flex-shrink: 0;
	}

	.toggle-label {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		cursor: pointer;
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.sr-only {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border-width: 0;
	}

	.server-meta {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.meta-endpoint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-family: var(--font-mono);
		overflow-wrap: anywhere;
	}

	.meta-item {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		overflow-wrap: anywhere;
	}

	.server-actions {
		flex-wrap: wrap;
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
		padding: var(--space-1) var(--space-0_5);
		border-radius: var(--radius-sm);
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
		min-width: 0;
		background: var(--color-surface);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		padding: var(--space-4);
		width: 100%;
		max-width: 520px;
		max-height: 85dvh;
		overscroll-behavior: contain;
		scroll-padding-block: 4rem 5rem;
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

	.form-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-disabled);
		font-style: italic;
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

	.form-input:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.form-textarea {
		resize: vertical;
		min-height: 4rem;
	}

	.trust-row {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		margin-top: var(--space-0_5);
	}

	.trust-row-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.trust-select {
		font-size: var(--font-size-xs);
		padding: var(--space-0_5) var(--space-2);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-sm);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		cursor: pointer;
	}

	.trust-select:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 1px;
	}

	.trust-section {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-3);
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.trust-section-header {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.trust-section-title {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.trust-section-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.trust-section-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		margin: 0;
		line-height: 1.5;
	}

	.form-actions {
		flex-wrap: wrap;
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
	}
</style>
