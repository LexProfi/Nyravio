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
	import { registerDraft } from '#lib/admin/drafts.ts';
	let baseline = $state('');
	function snapshot() {
		return JSON.stringify([
			formName,
			formProtocol,
			formEnabled,
			formIssuerUrl,
			formClientId,
			formClientSecret,
			formScopes,
			formIdpEntityId,
			formIdpSsoUrl,
			formSpEntityId,
			formIdpCertificates,
			formEmailAttr,
			formDisplayNameAttr,
			formRoleAttr,
			formDefaultRole,
			formJitProvisioning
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

	import { modalOverlay } from '#lib/components/modal-focus.ts';
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type {
		FederationProviderResponse,
		FederationProviderRequest,
		FederationProtocol
	} from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';
	import ConfirmDialog from '../ConfirmDialog.svelte';

	let providers = $state<FederationProviderResponse[]>([]);
	let saml = $state(false);
	let loading = $state(true);
	let error = $state('');

	let showForm = $state(false);
	let editingId = $state<string | null>(null);
	let saving = $state(false);

	let formName = $state('');
	let formProtocol = $state<FederationProtocol>('OIDC');
	let formEnabled = $state(true);
	let formIssuerUrl = $state('');
	let formClientId = $state('');
	let formClientSecret = $state('');
	let formScopes = $state('');
	let formIdpEntityId = $state('');
	let formIdpSsoUrl = $state('');
	let formSpEntityId = $state('');
	let formIdpCertificates = $state('');
	let formEmailAttr = $state('');
	let formDisplayNameAttr = $state('');
	let formRoleAttr = $state('');
	let formDefaultRole = $state('');
	let formJitProvisioning = $state(false);

	let deleteTargetId = $state<string | null>(null);
	let deleteTargetName = $state('');

	const canSave = $derived(formName.trim().length > 0);

	onMount(() => {
		loadProviders();
	});

	async function loadProviders() {
		loading = true;
		error = '';
		try {
			const directory = await adminApi.listFederationProviders();
			saml = directory.saml;
			providers = directory.providers.filter((p) => saml || p.protocol === 'OIDC');
		} catch (err) {
			error = err instanceof Error ? err.message : 'Failed to load providers';
		} finally {
			loading = false;
		}
	}

	function resetForm() {
		formName = '';
		formProtocol = 'OIDC';
		formEnabled = true;
		formIssuerUrl = '';
		formClientId = '';
		formClientSecret = '';
		formScopes = '';
		formIdpEntityId = '';
		formIdpSsoUrl = '';
		formSpEntityId = '';
		formIdpCertificates = '';
		formEmailAttr = '';
		formDisplayNameAttr = '';
		formRoleAttr = '';
		formDefaultRole = '';
		formJitProvisioning = false;
	}

	function openAdd() {
		resetForm();
		editingId = null;
		baseline = snapshot();
		showForm = true;
	}

	function openEdit(provider: FederationProviderResponse) {
		editingId = provider.id;
		formName = provider.providerName;
		formProtocol = provider.protocol;
		formEnabled = provider.enabled;
		formIssuerUrl = provider.issuerUrl ?? '';
		formClientId = provider.clientId ?? '';
		formClientSecret = '';
		formScopes = provider.scopes ?? '';
		formIdpEntityId = provider.idpEntityId ?? '';
		formIdpSsoUrl = provider.idpSsoUrl ?? '';
		formSpEntityId = provider.spEntityId ?? '';
		formIdpCertificates = '';
		formEmailAttr = provider.emailAttribute ?? '';
		formDisplayNameAttr = provider.displayNameAttribute ?? '';
		formRoleAttr = provider.roleAttribute ?? '';
		formDefaultRole = provider.defaultRole ?? '';
		formJitProvisioning = provider.jitProvisioning;
		baseline = snapshot();
		showForm = true;
	}

	function closeForm() {
		baseline = '';
		showForm = false;
		editingId = null;
	}

	function buildRequest(): FederationProviderRequest {
		const req: FederationProviderRequest = {
			providerName: formName.trim(),
			protocol: formProtocol,
			enabled: formEnabled
		};
		if (formIssuerUrl) req.issuerUrl = formIssuerUrl;
		if (formClientId) req.clientId = formClientId;
		if (formClientSecret) req.clientSecretRef = formClientSecret;
		if (formScopes) req.scopes = formScopes;
		if (formIdpEntityId) req.idpEntityId = formIdpEntityId;
		if (formIdpSsoUrl) req.idpSsoUrl = formIdpSsoUrl;
		if (formSpEntityId) req.spEntityId = formSpEntityId;
		if (formIdpCertificates) req.idpCertificates = formIdpCertificates;
		if (formEmailAttr) req.emailAttribute = formEmailAttr;
		if (formDisplayNameAttr) req.displayNameAttribute = formDisplayNameAttr;
		if (formRoleAttr) req.roleAttribute = formRoleAttr;
		if (formDefaultRole) req.defaultRole = formDefaultRole;
		req.jitProvisioning = formJitProvisioning;
		return req;
	}

	async function handleSave() {
		if (!canSave || saving) return;
		saving = true;
		try {
			const req = buildRequest();
			if (editingId) {
				const updated = await adminApi.updateFederationProvider(editingId, req);
				providers = providers.map((p) => (p.id === editingId ? updated : p));
				toast.success('Provider updated');
			} else {
				const created = await adminApi.createFederationProvider(req);
				providers = [...providers, created];
				toast.success('Provider created');
			}
			closeForm();
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to save provider');
		} finally {
			saving = false;
		}
	}

	function confirmDelete(provider: FederationProviderResponse) {
		deleteTargetId = provider.id;
		deleteTargetName = provider.providerName;
	}

	async function handleDelete() {
		if (!deleteTargetId) return;
		const id = deleteTargetId;
		deleteTargetId = null;
		try {
			await adminApi.deleteFederationProvider(id);
			providers = providers.filter((p) => p.id !== id);
			toast.success('Provider deleted');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to delete provider');
		}
	}

	async function toggleEnabled(provider: FederationProviderResponse) {
		try {
			const req: FederationProviderRequest = {
				providerName: provider.providerName,
				protocol: provider.protocol,
				enabled: !provider.enabled,
				jitProvisioning: provider.jitProvisioning
			};
			if (provider.issuerUrl) req.issuerUrl = provider.issuerUrl;
			if (provider.clientId) req.clientId = provider.clientId;
			if (provider.scopes) req.scopes = provider.scopes;
			if (provider.idpEntityId) req.idpEntityId = provider.idpEntityId;
			if (provider.idpSsoUrl) req.idpSsoUrl = provider.idpSsoUrl;
			if (provider.spEntityId) req.spEntityId = provider.spEntityId;
			if (provider.emailAttribute) req.emailAttribute = provider.emailAttribute;
			if (provider.displayNameAttribute) req.displayNameAttribute = provider.displayNameAttribute;
			if (provider.roleAttribute) req.roleAttribute = provider.roleAttribute;
			if (provider.defaultRole) req.defaultRole = provider.defaultRole;
			const updated = await adminApi.updateFederationProvider(provider.id, req);
			providers = providers.map((p) => (p.id === provider.id ? updated : p));
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update provider');
		}
	}
</script>

<div class="federation-section">
	{#if loading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={loadProviders}>Retry</Button>
		</div>
	{:else}
		<div class="section-toolbar">
			<span class="provider-count"
				>{providers.length} provider{providers.length !== 1 ? 's' : ''}</span
			>
			<Button variant="primary" size="sm" onclick={openAdd}>Add provider</Button>
		</div>

		{#if providers.length === 0}
			<p class="empty-text">No federation providers configured.</p>
		{:else}
			<div class="provider-list">
				{#each providers as provider (provider.id)}
					<div class="provider-card">
						<div class="provider-header">
							<div class="provider-info">
								<span class="provider-name">{provider.providerName}</span>
								<span class="provider-protocol">{provider.protocol}</span>
							</div>
							<label class="toggle-label">
								<input
									type="checkbox"
									checked={provider.enabled}
									onchange={() => toggleEnabled(provider)}
								/>
								<span class="toggle-text">{provider.enabled ? 'Enabled' : 'Disabled'}</span>
							</label>
						</div>
						<div class="provider-meta">
							{#if provider.issuerUrl}
								<span class="meta-item">Issuer: {provider.issuerUrl}</span>
							{/if}
							{#if provider.clientId}
								<span class="meta-item">Client: {provider.clientId}</span>
							{/if}
						</div>
						<div class="provider-actions">
							<button type="button" class="action-link" onclick={() => openEdit(provider)}
								>Edit</button
							>
							<button
								type="button"
								class="action-link destructive"
								onclick={() => confirmDelete(provider)}>Delete</button
							>
						</div>
					</div>
				{/each}
			</div>
		{/if}

		{#if showForm}
			<div
				class="form-overlay"
				role="dialog"
				aria-modal="true"
				aria-label={editingId ? 'Edit provider' : 'Add provider'}
				tabindex="-1"
				use:modalOverlay={dismiss}
			>
				<div class="form-card">
					<h3 class="form-title">{editingId ? 'Edit provider' : 'Add provider'}</h3>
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
							<label class="form-label" for="fed-name">Provider name *</label>
							<input id="fed-name" type="text" class="form-input" bind:value={formName} required />
						</div>
						<div class="form-row">
							<label class="form-label" for="fed-protocol">Protocol *</label>
							<select
								id="fed-protocol"
								disabled={!!editingId}
								class="form-input"
								bind:value={formProtocol}
							>
								<option value="OIDC">OIDC</option>
								{#if saml}<option value="SAML">SAML</option>{/if}
							</select>
						</div>
						<div class="form-row form-row-check">
							<label class="form-label">
								<input type="checkbox" bind:checked={formEnabled} />
								Enabled
							</label>
						</div>

						{#if formProtocol === 'OIDC'}
							<div class="form-row">
								<label class="form-label" for="fed-issuer">Issuer URL</label>
								<input
									id="fed-issuer"
									type="url"
									class="form-input"
									bind:value={formIssuerUrl}
									placeholder="https://accounts.example.com"
								/>
							</div>
							<div class="form-row">
								<label class="form-label" for="fed-client-id">Client ID</label>
								<input
									id="fed-client-id"
									type="text"
									class="form-input"
									bind:value={formClientId}
								/>
							</div>
							<div class="form-row">
								<label class="form-label" for="fed-client-secret">Client secret</label>
								<input
									id="fed-client-secret"
									type="password"
									class="form-input"
									bind:value={formClientSecret}
									placeholder={editingId ? '(unchanged if empty)' : ''}
								/>
							</div>
							<div class="form-row">
								<label class="form-label" for="fed-scopes">Scopes</label>
								<input
									id="fed-scopes"
									type="text"
									class="form-input"
									bind:value={formScopes}
									placeholder="openid profile email"
								/>
							</div>
						{:else}
							<div class="form-row">
								<label class="form-label" for="fed-idp-entity">IdP Entity ID</label>
								<input
									id="fed-idp-entity"
									type="text"
									class="form-input"
									bind:value={formIdpEntityId}
								/>
							</div>
							<div class="form-row">
								<label class="form-label" for="fed-idp-sso">IdP SSO URL</label>
								<input id="fed-idp-sso" type="url" class="form-input" bind:value={formIdpSsoUrl} />
							</div>
							<div class="form-row">
								<label class="form-label" for="fed-sp-entity">SP Entity ID</label>
								<input
									id="fed-sp-entity"
									type="text"
									class="form-input"
									bind:value={formSpEntityId}
								/>
							</div>
							<div class="form-row">
								<label class="form-label" for="fed-idp-certs">IdP Certificates</label>
								<textarea
									id="fed-idp-certs"
									class="form-textarea"
									bind:value={formIdpCertificates}
									rows={3}
									placeholder="PEM-encoded certificate"></textarea>
							</div>
						{/if}

						<div class="form-row">
							<label class="form-label" for="fed-email-attr">Email attribute</label>
							<input
								id="fed-email-attr"
								type="text"
								class="form-input"
								bind:value={formEmailAttr}
								placeholder="email"
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="fed-display-attr">Display name attribute</label>
							<input
								id="fed-display-attr"
								type="text"
								class="form-input"
								bind:value={formDisplayNameAttr}
								placeholder="name"
							/>
						</div>
						<div class="form-row">
							<label class="form-label" for="fed-role-attr">Role attribute (stored only)</label>
							<input id="fed-role-attr" type="text" class="form-input" bind:value={formRoleAttr} />
							<small
								>New accounts use the default role. Identity provider claims do not assign roles.</small
							>
						</div>
						<div class="form-row">
							<label class="form-label" for="fed-default-role">Default role</label>
							<input
								id="fed-default-role"
								type="text"
								class="form-input"
								bind:value={formDefaultRole}
								placeholder="USER"
							/>
						</div>
						<div class="form-row form-row-check">
							<label class="form-label">
								<input type="checkbox" bind:checked={formJitProvisioning} />
								Just-in-time provisioning
							</label>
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
	title="Delete provider"
	message="Are you sure you want to delete {deleteTargetName}? This action cannot be undone."
	confirmLabel="Delete"
	variant="destructive"
	onconfirm={handleDelete}
	oncancel={() => (deleteTargetId = null)}
/>

<style>
	.federation-section {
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
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.provider-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.provider-protocol {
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

	.provider-meta {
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

	.action-link.destructive {
		color: var(--color-interactive-destructive);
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

	.action-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}
</style>
