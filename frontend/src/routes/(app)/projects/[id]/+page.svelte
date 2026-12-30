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
	import ConversationActivity from '#lib/components/ConversationActivity.svelte';

	import { untrack } from 'svelte';
	import { goto } from '$app/navigation';
	import { toast } from 'svelte-sonner';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { groupByDate, formatRelativeShort } from '#lib/chat/dateGroups.ts';
	import { createCorpus as createCorpusApi } from '#lib/corpus/api.ts';
	import { SCOPE_LABELS } from '#lib/corpus/types.ts';
	import { formatFileSize } from '#lib/upload/types.ts';
	import SettingsTabs from '#lib/components/SettingsTabs.svelte';
	import ProjectHeader from '#lib/components/ProjectHeader.svelte';
	import MemberList from '#lib/components/MemberList.svelte';
	import AddMemberDialog from '#lib/components/AddMemberDialog.svelte';
	import BindCollectionDialog from '#lib/components/BindCollectionDialog.svelte';
	import DeleteProjectDialog from '#lib/components/DeleteProjectDialog.svelte';
	import ConversationListSkeleton from '#lib/components/ConversationListSkeleton.svelte';
	import EmptyState from '#lib/components/EmptyState.svelte';
	import Button from '#lib/components/Button.svelte';
	import Input from '#lib/components/Input.svelte';
	import Spinner from '#lib/components/Spinner.svelte';

	let { data } = $props();

	let activeTab = $state('conversations');
	let showAddMember = $state(false);
	let showDelete = $state(false);
	let isAddingMember = $state(false);
	let editName = $state('');
	let editDescription = $state('');
	let editSystemPrompt = $state('');
	let isSaving = $state(false);
	let showCreateCollection = $state(false);
	let newCollectionName = $state('');
	let isCreatingCollection = $state(false);
	let showBindDialog = $state(false);
	let unbindingCorpusId: string | null = $state(null);
	const SYSTEM_PROMPT_MAX_CHARS = 32768;

	let resolvedId = $state('');
	const project = $derived(projectStore.projects.find((p) => p.id === data.projectId));
	let personal = $state(false);
	let working = $state(false);
	const admin = $derived(
		authService.user?.role === 'ADMIN' || authService.user?.role === 'SYSTEM_ADMIN'
	);
	async function lifecycle(action: 'restore' | 'deletion-request') {
		if (!project || working) return;
		working = true;
		try {
			await projectStore.changeLifecycle(project.id, action);
			toast.success(action === 'restore' ? 'Project restored' : 'Deletion requested');
		} catch {
			toast.error('Project could not be updated');
		} finally {
			working = false;
		}
	}
	async function consent(id: string, name: string, allow: boolean) {
		if (!project || working) return;
		if (
			allow &&
			!window.confirm(
				`Allow all members of “${project.name}” to search “${name}” and send matching excerpts to the model? This includes future documents and members.`
			)
		)
			return;
		working = true;
		try {
			await projectStore.projectUse(project.id, id, allow);
		} catch {
			toast.error('Could not change collection access');
		} finally {
			working = false;
		}
	}
	const isOwner = $derived(authService.user?.id === project?.ownerId);
	const members = $derived(projectStore.getMembers(data.projectId));

	const projectThreads = $derived(projectStore.projectThreads);
	const dateGroups = $derived(groupByDate(projectThreads));
	const projectCorpora = $derived(projectStore.projectCorpora);
	const boundCorpora = $derived(projectStore.boundCorpora);
	const canManageCollections = $derived(isOwner && !project?.archived);
	const boundCorpusIds = $derived(boundCorpora.map((c) => c.id));

	const tabs = [
		{ id: 'conversations', label: 'Conversations' },
		{ id: 'collections', label: 'Collections' },
		{ id: 'members', label: 'Members' },
		{ id: 'settings', label: 'Settings' }
	];

	$effect(() => {
		const id = data.projectId;
		let current = true;
		untrack(() => {
			resolvedId = '';
			chatStore.beginNewConversation();
			void projectStore.loadProject(id).then((result) => {
				if (!current) return;
				resolvedId = id;
				if (!result && !project) return;
				void projectStore.loadMembers(id);
				void projectStore.loadProjectThreads(id);
				void projectStore.loadProjectCorpora(id);
				void projectStore.loadBoundCorpora(id);
			});
		});
		return () => {
			current = false;
		};
	});

	$effect(() => {
		if (project && resolvedId === data.projectId) {
			if (!project.archived && !project.managementOnly)
				projectStore.setContext({
					type: 'project',
					projectId: project.id,
					projectName: project.name
				});
			editName = project.name;
			editDescription = project.description ?? '';
			editSystemPrompt = project.systemPrompt ?? '';
		}
	});

	function handleBack() {
		projectStore.setContext({ type: 'personal' });
		goto('/');
	}

	function navigateToThread(threadId: string) {
		goto(`/chat/${threadId}`);
	}

	function navigateToCollection(id: string) {
		goto(`/collections/${id}`);
	}

	async function handleCreateCollection() {
		if (!canManageCollections || isCreatingCollection || !newCollectionName.trim()) return;
		isCreatingCollection = true;
		try {
			const corpus = await createCorpusApi({
				name: newCollectionName.trim(),
				scope: 'PROJECT_PRIVATE',
				projectId: data.projectId
			});
			showCreateCollection = false;
			newCollectionName = '';
			await projectStore.loadProjectCorpora(data.projectId);
			toast.success('Collection created');
			goto(`/collections/${corpus.id}`);
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to create collection');
		} finally {
			isCreatingCollection = false;
		}
	}

	async function handleBind(corpusId: string) {
		if (project?.archived || (!personal && !canManageCollections)) return;
		const ok = await projectStore.bindCorpus(data.projectId, corpusId);
		if (ok) {
			toast.success('Collection linked');
		} else {
			toast.error('Failed to link collection');
			throw new Error('Failed to link collection');
		}
	}

	async function handleUnbind(corpusId: string) {
		if (project?.archived || unbindingCorpusId) return;
		unbindingCorpusId = corpusId;
		try {
			const ok = await projectStore.unbindCorpus(data.projectId, corpusId);
			if (ok) {
				toast.success('Collection unlinked');
			} else {
				toast.error('Failed to unlink collection');
			}
		} finally {
			unbindingCorpusId = null;
		}
	}

	function startNewConversation() {
		goto('/');
	}

	async function handleAddMember(userId: string) {
		isAddingMember = true;
		try {
			await projectStore.addMember(data.projectId, userId);
			showAddMember = false;
			toast.success('Member added');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to add member');
		} finally {
			isAddingMember = false;
		}
	}

	async function handleRemoveMember(userId: string) {
		try {
			await projectStore.removeMember(data.projectId, userId);
			toast.success('Member removed');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to remove member');
		}
	}

	async function handleSaveSettings() {
		if (!project) return;
		isSaving = true;
		try {
			await projectStore.updateProject(project.id, {
				name: editName.trim(),
				description: editDescription.trim(),
				systemPrompt: editSystemPrompt.trim()
			});
			toast.success('Project updated');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to update project');
		} finally {
			isSaving = false;
		}
	}

	async function handleArchive() {
		if (!project) return;
		try {
			await projectStore.archiveProject(project.id);
			toast.success('Project archived');
			goto('/');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to archive project');
		}
	}

	async function handleDelete() {
		if (!project) return;
		showDelete = false;
		try {
			await projectStore.deleteProject(project.id);
			toast.success('Project deleted');
			goto('/');
		} catch (err) {
			toast.error(err instanceof Error ? err.message : 'Failed to delete project');
		}
	}
</script>

<div class="project-page">
	{#if resolvedId !== data.projectId}
		<div class="loading-state">
			<Spinner size="lg" />
		</div>
	{:else if !project}
		<div class="unavailable">
			<h1>Project unavailable</h1>
			<Button onclick={handleBack}>Back to conversations</Button>
		</div>
	{:else}
		<ProjectHeader {project} onback={handleBack} />

		<SettingsTabs {tabs} {activeTab} onchange={(id) => (activeTab = id)} />

		<div class="tab-content">
			{#if activeTab === 'conversations'}
				<div id="tabpanel-conversations" role="tabpanel" aria-labelledby="tab-conversations">
					{#if projectStore.isLoadingProjectThreads}
						<ConversationListSkeleton />
					{:else if projectThreads.length === 0}
						<EmptyState
							heading="No conversations yet"
							description={project.managementOnly
								? 'Project administration does not grant access to chats.'
								: project.archived
									? 'This project is archived.'
									: 'Start a conversation while this project is selected to see it here.'}
							actionLabel={project.archived || project.managementOnly
								? undefined
								: 'New conversation'}
							onaction={startNewConversation}
						/>
					{:else}
						<div class="project-conversations">
							<div class="conversations-header">
								<span class="conversations-count">
									{projectThreads.length} conversation{projectThreads.length !== 1 ? 's' : ''}
								</span>
								{#if !project.archived && !project.managementOnly}
									<Button variant="primary" size="sm" onclick={startNewConversation}>
										New conversation
									</Button>
								{/if}
							</div>

							{#each dateGroups as group (group.label)}
								<div class="conversation-group">
									<div class="group-label">{group.label}</div>
									<div class="group-threads" role="list">
										{#each group.threads as thread (thread.id)}
											<div role="listitem">
												<button
													type="button"
													class="thread-row"
													onclick={() => navigateToThread(thread.id)}
												>
													<span class="thread-title">
														{thread.title || 'New conversation'}
													</span>
													<ConversationActivity
														state={chatStore.activityFor?.(thread.id, thread)}
													/>
													<time
														class="thread-time"
														datetime={thread.updatedAt}
														title={new Date(thread.updatedAt).toLocaleString()}
													>
														{formatRelativeShort(thread.updatedAt)}
													</time>
												</button>
											</div>
										{/each}
									</div>
								</div>
							{/each}
						</div>
					{/if}
				</div>
			{:else if activeTab === 'collections'}
				{#snippet createCollection()}<Button
						variant="primary"
						size="sm"
						onclick={() => (showCreateCollection = true)}
					>
						New collection
					</Button>{/snippet}
				{#snippet linkCollection()}<Button
						variant="secondary"
						size="sm"
						onclick={() => {
							personal = false;
							showBindDialog = true;
						}}
					>
						Link collection
					</Button>{/snippet}
				{#snippet collectionActions()}{#if canManageCollections}{@render createCollection()}{@render linkCollection()}{/if}{@render personalLink()}{/snippet}
				{#snippet personalLink()}{#if !project.archived && !project.managementOnly}<Button
							variant="secondary"
							size="sm"
							onclick={() => {
								personal = true;
								showBindDialog = true;
							}}>Link personal collection</Button
						>{/if}{/snippet}
				<div id="tabpanel-collections" role="tabpanel" aria-labelledby="tab-collections">
					{#if projectStore.isLoadingProjectCorpora}
						<div class="loading-state">
							<Spinner size="lg" />
						</div>
					{:else if projectCorpora.length === 0 && boundCorpora.length === 0 && !showCreateCollection && !projectStore.isLoadingBoundCorpora}
						<EmptyState
							heading="No collections yet"
							description={canManageCollections
								? 'Create a collection or link a shared one to this project.'
								: 'This project has no collections yet.'}
							actions={project.archived || project.managementOnly ? undefined : collectionActions}
						/>
					{:else}
						<div class="project-collections">
							<div class="collections-header">
								<span class="collections-count">
									{projectStore.projectCorporaTotalElements}
									collection{projectStore.projectCorporaTotalElements !== 1 ? 's' : ''}
								</span>
								{#if canManageCollections}
									{@render createCollection()}
								{/if}
							</div>

							{#if showCreateCollection && canManageCollections}
								<form
									class="create-collection-form"
									onsubmit={(e) => {
										e.preventDefault();
										handleCreateCollection();
									}}
								>
									<Input
										label="Collection name"
										bind:value={newCollectionName}
										maxlength={255}
										placeholder="e.g. Project Knowledge Base"
									/>
									<div class="create-collection-actions">
										<Button
											type="button"
											variant="secondary"
											size="sm"
											onclick={() => {
												showCreateCollection = false;
												newCollectionName = '';
											}}
										>
											Cancel
										</Button>
										<Button
											variant="primary"
											size="sm"
											disabled={isCreatingCollection || !newCollectionName.trim()}
										>
											{isCreatingCollection ? 'Creating...' : 'Create'}
										</Button>
									</div>
								</form>
							{/if}

							{#each projectCorpora as corpus (corpus.id)}
								<button
									type="button"
									class="collection-row"
									onclick={() => navigateToCollection(corpus.id)}
								>
									<div class="collection-row-main">
										<span class="collection-row-name">{corpus.name}</span>
										{#if !corpus.enabled}
											<span class="collection-row-disabled">disabled</span>
										{/if}
									</div>
									<div class="collection-row-meta">
										<span>
											{corpus.fileCount}
											{corpus.fileCount === 1 ? 'file' : 'files'}
										</span>
										<span class="meta-sep">&middot;</span>
										<span>{formatFileSize(corpus.totalSizeBytes)}</span>
										<span class="meta-sep">&middot;</span>
										<span>
											{corpus.chunkCount.toLocaleString()}
											{corpus.chunkCount === 1 ? 'chunk' : 'chunks'}
										</span>
									</div>
								</button>
							{/each}

							{#if boundCorpora.length > 0 || !project.archived}
								<div class="bound-section-header">
									<span class="bound-section-label">Linked collections</span
									>{@render personalLink()}
									{#if canManageCollections}
										{@render linkCollection()}
									{/if}
								</div>

								{#if projectStore.isLoadingBoundCorpora}
									<div class="loading-state"><Spinner size="sm" /></div>
								{:else if boundCorpora.length === 0}
									<p class="bound-empty">No linked collections.</p>
								{:else}
									{#each boundCorpora as corpus (corpus.id)}
										<div class="bound-row">
											<button
												type="button"
												class="bound-row-link"
												disabled={corpus.scope === 'USER_PRIVATE' && !corpus.owned}
												onclick={() => navigateToCollection(corpus.id)}
											>
												<div class="collection-row-main">
													<span
														class="scope-dot {corpus.scope === 'TENANT_SHARED'
															? 'scope-shared'
															: 'scope-personal'}"
													></span>
													<span class="collection-row-name">{corpus.name}</span>
													<span class="scope-label">{SCOPE_LABELS[corpus.scope]}</span>
												</div>
												{#if corpus.scope === 'USER_PRIVATE'}<div class="collection-row-meta">
														{corpus.projectUse
															? 'Members can search and send excerpts to the model'
															: 'Only you'}
													</div>{/if}
											</button>
											{#if corpus.scope === 'USER_PRIVATE' && corpus.owned && !project.archived}
												<Button
													variant="secondary"
													size="sm"
													disabled={working}
													onclick={() => consent(corpus.id, corpus.name, !corpus.projectUse)}
													>{corpus.projectUse ? 'Revoke access' : 'Allow project use'}</Button
												>
											{/if}
											{#if !project.archived && corpus.createdBy === authService.user?.id}
												<button
													type="button"
													class="unlink-btn"
													onclick={() => handleUnbind(corpus.id)}
													disabled={unbindingCorpusId === corpus.id}
													title="Unlink from project"
												>
													{unbindingCorpusId === corpus.id ? '...' : '\u00d7'}
												</button>
											{/if}
										</div>
									{/each}
								{/if}
							{/if}
						</div>
					{/if}
				</div>
			{:else if activeTab === 'members'}
				<div id="tabpanel-members" role="tabpanel" aria-labelledby="tab-members">
					<MemberList
						{members}
						ownerId={project.ownerId}
						isLoading={projectStore.isLoadingMembers}
						onadd={canManageCollections ? () => (showAddMember = true) : undefined}
						onremove={canManageCollections ? handleRemoveMember : undefined}
					/>
				</div>
			{:else if activeTab === 'settings'}
				<div id="tabpanel-settings" role="tabpanel" aria-labelledby="tab-settings">
					{#if project.deletionRequested}<p>
							Deletion requested. An administrator must approve permanent deletion.
						</p>
						{#if admin}<Button variant="destructive" size="sm" onclick={() => (showDelete = true)}
								>Delete permanently</Button
							>{/if}{/if}
					{#if isOwner}{#if !project.archived && !project.managementOnly}
							<form
								class="settings-form"
								onsubmit={(e) => {
									e.preventDefault();
									handleSaveSettings();
								}}
							>
								<Input label="Project name" bind:value={editName} maxlength={255} />
								<div class="textarea-group">
									<label for="edit-description" class="textarea-label">Description</label>
									<textarea
										id="edit-description"
										class="textarea-field"
										bind:value={editDescription}
										maxlength={5000}
										rows={4}></textarea>
								</div>
								<div class="textarea-group">
									<label for="edit-system-prompt" class="textarea-label">
										System instructions
									</label>
									<textarea
										id="edit-system-prompt"
										class="textarea-field textarea-mono"
										bind:value={editSystemPrompt}
										maxlength={SYSTEM_PROMPT_MAX_CHARS}
										rows={5}
										placeholder="Custom system instructions for conversations in this project..."
										aria-describedby="edit-system-prompt-hint"></textarea>
									<div class="field-meta">
										<p id="edit-system-prompt-hint" class="field-hint">
											Applied to all conversations within this project as part of the system prompt
											cascade.
										</p>
										<span
											class="char-count"
											class:near-limit={editSystemPrompt.length > SYSTEM_PROMPT_MAX_CHARS * 0.9}
										>
											{editSystemPrompt.length.toLocaleString()} / {SYSTEM_PROMPT_MAX_CHARS.toLocaleString()}
										</span>
									</div>
								</div>
								<div class="form-actions">
									<Button
										variant="primary"
										size="sm"
										onclick={handleSaveSettings}
										disabled={isSaving}
									>
										{isSaving ? 'Saving...' : 'Save changes'}
									</Button>
								</div>
							</form>{/if}
						<div class="danger-zone">
							<h3 class="danger-title">Danger zone</h3>
							{#if !project.archived && !project.managementOnly}
								<div class="danger-action">
									<div class="danger-info">
										<span class="danger-label">Archive project</span>
										<span class="danger-desc">
											Keep existing conversations available to read and prevent new ones.
										</span>
									</div>
									<Button variant="secondary" size="sm" onclick={handleArchive}>Archive</Button>
								</div>
							{:else}<Button
									variant="secondary"
									size="sm"
									disabled={working}
									onclick={() => lifecycle('restore')}
									>{project.deletionRequested
										? 'Restore and cancel deletion'
										: 'Restore project'}</Button
								>{/if}
							{#if !project.deletionRequested}<div class="danger-action">
									<span class="danger-desc"
										>Archive the project and request permanent deletion by an administrator.</span
									>
									<Button
										variant="destructive"
										size="sm"
										disabled={working}
										onclick={() => lifecycle('deletion-request')}>Request deletion</Button
									>
								</div>{/if}
						</div>
					{:else}
						<div class="readonly-notice">
							<p>Only the project owner can change these settings.</p>
						</div>
						<div class="settings-readonly">
							<div class="readonly-field">
								<span class="readonly-label">Name</span>
								<span class="readonly-value">{project.name}</span>
							</div>
							<div class="readonly-field">
								<span class="readonly-label">Description</span>
								<span class="readonly-value">{project.description || 'No description'}</span>
							</div>
							{#if project.systemPrompt}
								<div class="readonly-field">
									<span class="readonly-label">System instructions</span>
									<pre class="readonly-pre">{project.systemPrompt}</pre>
								</div>
							{/if}
						</div>
					{/if}
				</div>
			{/if}
		</div>
	{/if}
</div>

<AddMemberDialog
	open={showAddMember}
	isLoading={isAddingMember}
	onclose={() => (showAddMember = false)}
	onadd={handleAddMember}
/>

<DeleteProjectDialog
	open={showDelete}
	projectName={project?.name ?? ''}
	onconfirm={handleDelete}
	oncancel={() => (showDelete = false)}
/>

<BindCollectionDialog
	open={showBindDialog && !project?.archived && (personal || canManageCollections)}
	{personal}
	{boundCorpusIds}
	onclose={() => (showBindDialog = false)}
	onbind={handleBind}
/>

<style>
	.project-page {
		width: 100%;
		min-width: 0;
		max-width: 720px;
		margin: 0 auto;
		padding: var(--space-6) var(--space-6) var(--space-12);
		height: 100%;
		overflow-y: auto;
	}

	.unavailable {
		display: grid;
		justify-items: center;
		gap: var(--space-4);
		padding: var(--space-8) var(--space-4);
		text-align: center;
	}

	.loading-state {
		display: flex;
		justify-content: center;
		padding: var(--space-16) 0;
	}

	.tab-content {
		min-height: 200px;
	}

	.project-conversations {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.conversations-header {
		flex-wrap: wrap;
		gap: var(--space-2);
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding-bottom: var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.conversations-count {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		font-variant-numeric: tabular-nums;
	}

	.conversation-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.group-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wider);
		padding: var(--space-1) 0;
	}

	.group-threads {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.thread-row {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.thread-row:hover {
		background: var(--color-state-hover-bg);
	}

	.thread-row:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.thread-title {
		flex: 1;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.thread-time {
		flex-shrink: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
	}

	@media (prefers-reduced-motion: reduce) {
		.thread-row {
			transition: none;
		}
	}

	.settings-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
		max-width: 480px;
	}

	.textarea-group {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.textarea-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.textarea-field {
		width: 100%;
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background-color: var(--color-surface);
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		line-height: var(--leading-relaxed);
		resize: vertical;
	}

	.textarea-field::placeholder {
		color: var(--color-text-disabled);
	}

	.textarea-field:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.form-actions {
		display: flex;
		justify-content: flex-start;
	}

	.danger-zone {
		margin-top: var(--space-10);
		padding-top: var(--space-6);
		border-top: 1px solid var(--color-border-subtle);
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.danger-title {
		font-size: var(--font-size-base);
		font-weight: var(--font-weight-semibold);
		color: var(--color-interactive-destructive);
		margin: 0;
	}

	.danger-action {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-4);
		padding: var(--space-4);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
	}

	.danger-info {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.danger-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
	}

	.danger-desc {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.readonly-notice {
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
		margin-bottom: var(--space-4);
	}

	.readonly-notice p {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		margin: 0;
	}

	.settings-readonly {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.readonly-field {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
	}

	.readonly-label {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-secondary);
	}

	.readonly-value {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
	}

	.readonly-pre {
		font-size: var(--font-size-xs);
		font-family: var(--font-mono);
		color: var(--color-text-primary);
		white-space: pre-wrap;
		word-break: break-word;
		margin: 0;
		padding: var(--space-2) var(--space-3);
		background: var(--color-surface-sunken);
		border-radius: var(--radius-md);
	}

	.textarea-mono {
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
	}

	.field-meta {
		display: flex;
		justify-content: space-between;
		align-items: flex-start;
		gap: var(--space-3);
	}

	.field-hint {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		margin: 0;
		line-height: 1.4;
	}

	.char-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
		flex-shrink: 0;
	}

	.char-count.near-limit {
		color: var(--color-feedback-warning-fg);
	}

	/* Collections tab */

	.project-collections {
		display: flex;
		flex-direction: column;
		gap: var(--space-2);
	}

	.collections-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding-bottom: var(--space-3);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.collections-count {
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		font-variant-numeric: tabular-nums;
	}

	.create-collection-form {
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
		padding: var(--space-4);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
	}

	.create-collection-actions {
		display: flex;
		gap: var(--space-2);
		justify-content: flex-end;
	}

	.collection-row {
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		width: 100%;
		padding: var(--space-2_5) var(--space-3);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		text-align: left;
		cursor: pointer;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.collection-row:hover {
		background: var(--color-state-hover-bg);
	}

	.collection-row:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.collection-row-main {
		display: flex;
		align-items: center;
		gap: var(--space-2);
	}

	.collection-row-name {
		flex: 1;
		min-width: 0;
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.collection-row-disabled {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		padding: 0 var(--space-1_5);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-sm);
	}

	.collection-row-meta {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.meta-sep {
		color: var(--color-text-disabled);
	}

	@media (prefers-reduced-motion: reduce) {
		.collection-row {
			transition: none;
		}
	}

	/* Linked collections */

	.bound-section-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding-top: var(--space-4);
		margin-top: var(--space-2);
		border-top: 1px solid var(--color-border-subtle);
	}

	.bound-section-label {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-tertiary);
		text-transform: uppercase;
		letter-spacing: var(--tracking-wider);
	}

	.bound-empty {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		font-style: italic;
		margin: 0;
		padding: var(--space-2) 0;
	}

	.bound-row {
		display: flex;
		align-items: center;
		gap: var(--space-1);
	}

	.bound-row-link {
		flex: 1;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: var(--space-1);
		padding: var(--space-2_5) var(--space-3);
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		text-align: left;
		cursor: pointer;
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.bound-row-link:hover {
		background: var(--color-state-hover-bg);
	}

	.bound-row-link:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.scope-dot {
		width: 6px;
		height: 6px;
		border-radius: 50%;
		flex-shrink: 0;
	}

	.scope-dot.scope-shared {
		background-color: var(--color-feedback-success-fg);
	}

	.scope-dot.scope-personal {
		background-color: var(--color-accent-base);
	}

	.scope-label {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
		flex-shrink: 0;
	}

	.unlink-btn {
		flex-shrink: 0;
		width: 28px;
		height: 28px;
		display: flex;
		align-items: center;
		justify-content: center;
		border: none;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-tertiary);
		font-size: var(--font-size-base);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.unlink-btn:hover:not(:disabled) {
		color: var(--color-interactive-destructive);
		background: var(--color-state-hover-bg);
	}

	.unlink-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.unlink-btn:disabled {
		opacity: 0.5;
		cursor: default;
	}

	@media (prefers-reduced-motion: reduce) {
		.bound-row-link,
		.unlink-btn {
			transition: none;
		}
	}
</style>
