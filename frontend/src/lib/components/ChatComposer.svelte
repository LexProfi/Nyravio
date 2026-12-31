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
	import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
	import { onDestroy, tick, untrack } from 'svelte';
	import {
		draftKey,
		flushDraft,
		loadDraft,
		removeDraft,
		scheduleDraft
	} from '#lib/chat/draftStore.svelte.ts';
	import { uploadStore } from '#lib/upload/store.svelte.ts';
	import { isImageType } from '#lib/upload/types.ts';
	import { errorStore } from '#lib/errors/store.svelte.ts';
	import { promptLibraryStore } from '#lib/promptLibrary/store.svelte.ts';
	import type { PromptTemplate } from '#lib/promptLibrary/types.ts';
	import { autocompleteStore } from '#lib/chat/autocomplete.svelte.ts';
	import { sttStore } from '#lib/stt/store.svelte.ts';
	import { hapticPulse } from '#lib/utils/haptic.ts';
	import AttachmentStrip from './AttachmentStrip.svelte';
	import GhostText from './GhostText.svelte';
	import MicButton from './MicButton.svelte';
	import { toast } from 'svelte-sonner';

	let {
		onsend,
		onstop,
		draftContext = '',
		unsentContent = null,
		onrecover,
		oncanceledit,
		isStreaming = false,
		disabled = false,
		sendBlocked = false,
		placeholder = 'Send a message...',
		prefill = ''
	}: {
		onsend: (
			content: string,
			fileIds?: string[],
			systemComponent?: string,
			webSearchEnabled?: boolean
		) => boolean | void | Promise<boolean | void>;
		onstop?: () => void;
		draftContext?: string;
		unsentContent?: string | null;
		onrecover?: () => void;
		oncanceledit?: () => void;
		isStreaming?: boolean;
		disabled?: boolean;
		sendBlocked?: boolean;
		placeholder?: string;
		prefill?: string;
	} = $props();

	// The parent keys each instance by conversation (or workspace) and edit target.
	const key = untrack(() => draftKey(draftContext));
	let value = $state(untrack(() => loadDraft(key)));
	let initialized = false;
	let disposed = false;

	$effect(() => {
		const text = value;
		resize();
		if (initialized) untrack(() => scheduleDraft(key, text));
		initialized = true;
	});

	let recovered: string | null = null;
	$effect(() => {
		const content = unsentContent;
		untrack(() => {
			if (content !== null && !value) {
				onrecover?.();
				recovered = content;
				value = content;
			} else if (!content && recovered) {
				if (isStreaming && value === recovered) value = '';
				recovered = null;
			}
		});
	});

	function flush() {
		flushDraft(key);
	}
	onDestroy(() => {
		disposed = true;
		flush();
		autocompleteStore.clear();
		promptLibraryStore.clearPendingSystemComponent();
	});
	let webSearchEnabled = $state(false);
	let textarea: HTMLTextAreaElement | undefined = $state(undefined);
	let fileInput: HTMLInputElement | undefined = $state(undefined);
	let composing = $state(false);
	let sendBtnEl: HTMLButtonElement | undefined = $state(undefined);
	let sendPending = $state(false);

	let textareaScrollTop = $state(0);
	let inputHistory: string[] = $state([]);
	let historyIndex = $state(-1);
	let historyDraft = $state('');
	const MAX_HISTORY = 50;

	let showSlashOverlay = $state(false);
	let slashFilter = $state('');
	let slashIndex = $state(0);
	let showVariableForm = $state(false);
	let selectedPrompt: PromptTemplate | null = $state(null);
	let variableValues: Record<string, string> = $state({});
	let showSystemPreview = $state(false);

	const filteredPrompts = $derived(
		showSlashOverlay
			? promptLibraryStore.prompts
					.filter((p) => !slashFilter || p.title.toLowerCase().includes(slashFilter.toLowerCase()))
					.slice(0, 15)
			: []
	);

	$effect(() => {
		// eslint-disable-next-line @typescript-eslint/no-unused-expressions
		slashIndex;
		if (showSlashOverlay && filteredPrompts.length > 0) {
			requestAnimationFrame(() => {
				const active = document.querySelector('.slash-item-active');
				active?.scrollIntoView({ block: 'nearest' });
			});
		}
	});

	$effect(() => {
		if (prefill && textarea) {
			value = prefill;
			textarea.focus();
		}
	});

	$effect(() => {
		autocompleteStore.checkEnabled();
		if (sttStore.isSupported) void sttStore.refresh();
	});

	// The sidebar can finish collapsing after the viewport resize event.
	$effect(() => {
		if (!textarea || typeof ResizeObserver === 'undefined') return;
		let width = textarea.clientWidth;
		const observer = new ResizeObserver(() => {
			if (textarea && textarea.clientWidth !== width) {
				width = textarea.clientWidth;
				resize();
			}
		});
		observer.observe(textarea);
		return () => observer.disconnect();
	});

	function resize() {
		if (!textarea) return;
		textarea.style.height = 'auto';
		const vh = window.visualViewport?.height ?? window.innerHeight;
		const maxHeight = vh * 0.4;
		textarea.style.height = `${Math.min(textarea.scrollHeight, maxHeight)}px`;
	}

	function handleInput() {
		if (value === '/') {
			showSlashOverlay = true;
			slashFilter = '';
			slashIndex = 0;
			promptLibraryStore.loadPromptsForSlash();
		} else if (showSlashOverlay && value.startsWith('/')) {
			slashFilter = value.slice(1);
			slashIndex = 0;
		} else if (showSlashOverlay && !value.startsWith('/')) {
			showSlashOverlay = false;
		}

		autocompleteStore.dismissCompletion();
		if (
			autocompleteStore.enabled &&
			!composing &&
			!showSlashOverlay &&
			value.length >= 5 &&
			textarea &&
			textarea.selectionStart === value.length
		) {
			autocompleteStore.requestCompletion(value);
		}
	}

	function handleKeydown(event: KeyboardEvent) {
		if (event.key === 'Enter' && !event.shiftKey && !composing && !event.isComposing && dictating) {
			event.preventDefault();
			if (sttStore.state === 'listening') void sttStore.stopAndTranscribe();
			return;
		}
		if (event.key === 'Escape' && dictating) {
			event.preventDefault();
			event.stopPropagation();
			sttStore.cancel();
			return;
		}
		if (event.key === 'Escape' && oncanceledit && !composing) {
			event.preventDefault();
			event.stopPropagation();
			oncanceledit();
			return;
		}
		if (
			autocompleteStore.completion &&
			!showSlashOverlay &&
			textarea &&
			textarea.selectionStart === value.length
		) {
			if (event.key === 'Tab' || event.key === 'ArrowRight') {
				event.preventDefault();
				const text = autocompleteStore.acceptCompletion();
				if (text) {
					value += text;
					requestAnimationFrame(() => {
						if (textarea) {
							textarea.setSelectionRange(value.length, value.length);
						}
					});
				}
				return;
			}
			if (event.key === 'Escape') {
				event.preventDefault();
				autocompleteStore.dismissCompletion();
				return;
			}
		}

		if (showSlashOverlay) {
			if (event.key === 'ArrowDown') {
				event.preventDefault();
				slashIndex = Math.min(slashIndex + 1, filteredPrompts.length - 1);
				return;
			}
			if (event.key === 'ArrowUp') {
				event.preventDefault();
				slashIndex = Math.max(slashIndex - 1, 0);
				return;
			}
			if (event.key === 'Enter' && !event.shiftKey) {
				event.preventDefault();
				const selected = filteredPrompts[slashIndex];
				if (selected) selectPrompt(selected);
				return;
			}
			if (event.key === 'Escape') {
				event.preventDefault();
				showSlashOverlay = false;
				return;
			}
		}
		if (
			event.key === 'ArrowUp' &&
			!composing &&
			inputHistory.length > 0 &&
			textarea &&
			textarea.selectionStart === 0 &&
			textarea.selectionEnd === 0 &&
			!value.includes('\n')
		) {
			event.preventDefault();
			if (historyIndex === -1) historyDraft = value;
			const nextIndex = Math.min(historyIndex + 1, inputHistory.length - 1);
			if (nextIndex !== historyIndex) {
				historyIndex = nextIndex;
				value = inputHistory[inputHistory.length - 1 - historyIndex];
			}
			return;
		}

		if (event.key === 'ArrowDown' && !composing && historyIndex >= 0 && textarea) {
			event.preventDefault();
			historyIndex -= 1;
			if (historyIndex < 0) {
				historyIndex = -1;
				value = historyDraft;
			} else {
				value = inputHistory[inputHistory.length - 1 - historyIndex];
			}
			return;
		}

		if (
			event.key === 'Enter' &&
			!event.shiftKey &&
			!composing &&
			!event.isComposing &&
			(preferencesStore.preferences.sendBehavior !== 'MODIFIER_SENDS' ||
				event.ctrlKey ||
				event.metaKey)
		) {
			event.preventDefault();
			send();
		}
	}

	function selectPrompt(prompt: PromptTemplate) {
		showSlashOverlay = false;
		if (prompt.variables.length > 0) {
			selectedPrompt = prompt;
			variableValues = {};
			for (const v of prompt.variables) {
				variableValues[v.name] = v.defaultValue ?? '';
			}
			showVariableForm = true;
		} else {
			applyPrompt(prompt, {});
		}
	}

	function applyPrompt(prompt: PromptTemplate, values: Record<string, string>) {
		const result = promptLibraryStore.invokePrompt(prompt, values);
		value = result.userText ?? '';
		textarea?.focus();
	}

	function submitVariableForm() {
		if (!selectedPrompt) return;
		applyPrompt(selectedPrompt, variableValues);
		showVariableForm = false;
		selectedPrompt = null;
	}

	function cancelVariableForm() {
		showVariableForm = false;
		selectedPrompt = null;
		promptLibraryStore.clearPendingSystemComponent();
		value = '';
	}

	function handlePaste(event: ClipboardEvent) {
		const dataItems = event.clipboardData?.items;
		if (!dataItems || dataItems.length === 0) return;

		const imageFiles: File[] = [];
		for (const item of dataItems) {
			if (item.kind === 'file') {
				const file = item.getAsFile();
				if (file && isImageType(file.type)) imageFiles.push(file);
			}
		}
		if (imageFiles.length === 0) return;

		event.preventDefault();
		const errors = uploadStore.addFiles(imageFiles);
		for (const error of errors) {
			toast.error(error);
		}
	}

	function openFilePicker() {
		fileInput?.click();
	}

	function handleFileSelect() {
		if (!fileInput?.files || fileInput.files.length === 0) return;
		const errors = uploadStore.addFiles(fileInput.files);
		for (const error of errors) {
			toast.error(error);
		}
		fileInput.value = '';
	}

	function shakeSendButton() {
		if (!sendBtnEl) return;
		sendBtnEl.classList.add('shake');
		setTimeout(() => sendBtnEl?.classList.remove('shake'), 200);
	}

	async function send() {
		if (dictating) return;
		if (errorStore.isRateLimited) {
			shakeSendButton();
			return;
		}
		const trimmed = value.trim();
		if (!canSend) return;

		const fileIds = uploadStore.getReadyFileIds();
		const systemComponent = promptLibraryStore.pendingSystemComponent ?? undefined;
		sendPending = true;
		try {
			const accepted = await onsend(
				trimmed,
				fileIds.length > 0 ? fileIds : undefined,
				systemComponent,
				webSearchEnabled ? true : undefined
			);
			if (disposed || accepted === false) return; // keep draft and uploads for retry
			if (trimmed && inputHistory[inputHistory.length - 1] !== trimmed) {
				inputHistory.push(trimmed);
				if (inputHistory.length > MAX_HISTORY) inputHistory.shift();
			}
			historyIndex = -1;
			historyDraft = '';
			if (value.trim() === trimmed) {
				removeDraft(key);
				value = '';
			}
			if (systemComponent === promptLibraryStore.pendingSystemComponent) {
				promptLibraryStore.clearPendingSystemComponent();
			}
			autocompleteStore.clear();
			hapticPulse();
			uploadStore.clearAll();
			if (textarea) {
				textarea.focus();
			}
		} catch (error) {
			toast.error(error instanceof Error ? error.message : 'Failed to send message');
		} finally {
			sendPending = false;
		}
	}

	function stop() {
		if (onstop) onstop();
	}

	function handleScroll() {
		if (textarea) {
			textareaScrollTop = textarea.scrollTop;
		}
	}

	async function handleTranscript(text: string) {
		if (disposed || !textarea) return;
		autocompleteStore.dismissCompletion();
		const position = textarea.selectionEnd;
		const before = value.slice(0, position);
		const after = value.slice(position);
		const leading = before && !/[\s([{«]$/u.test(before) && !/^[.,!?;:]/u.test(text) ? ' ' : '';
		const trailing = after && !/^[\s.,!?;:)\]}»]/u.test(after) ? ' ' : '';
		const inserted = before + leading + text;
		value = inserted + trailing + after;
		await tick();
		if (disposed || !textarea) return;
		textarea.focus();
		textarea.setSelectionRange(inserted.length, inserted.length);
	}

	const dictating = $derived(
		sttStore.state === 'requesting' ||
			sttStore.state === 'listening' ||
			sttStore.state === 'processing'
	);
	const canSend = $derived(
		!dictating &&
			(value.trim().length > 0 || (!oncanceledit && uploadStore.getReadyFileIds().length > 0)) &&
			!isStreaming &&
			!sendBlocked &&
			!disabled &&
			!sendPending &&
			!uploadStore.hasPending &&
			!errorStore.isRateLimited
	);
</script>

<svelte:window onpagehide={flush} onblur={flush} onresize={resize} />
<svelte:document onvisibilitychange={flush} />
<div class="composer" class:disabled role="region" aria-label="Message composer">
	{#if oncanceledit}
		<div class="edit-banner">
			<span role="status">Editing message</span>
			<button type="button" onclick={oncanceledit}>Cancel edit</button>
		</div>
	{/if}
	<input
		bind:this={fileInput}
		type="file"
		multiple
		class="file-input-hidden"
		onchange={handleFileSelect}
		tabindex="-1"
		aria-hidden="true"
	/>

	{#if uploadStore.hasFiles}
		<AttachmentStrip
			files={uploadStore.files}
			onremove={(id) => uploadStore.removeFile(id)}
			onretry={(id) => uploadStore.retryFile(id)}
		/>
	{/if}

	{#if promptLibraryStore.pendingSystemComponent}
		<div class="system-injection-indicator">
			<div class="system-injection-badge">
				<button
					type="button"
					class="system-injection-toggle"
					onclick={() => (showSystemPreview = !showSystemPreview)}
					aria-expanded={showSystemPreview}
				>
					<svg
						width="14"
						height="14"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						aria-hidden="true"
					>
						<path d="M12 2L2 7l10 5 10-5-10-5z" /><path d="M2 17l10 5 10-5" /><path
							d="M2 12l10 5 10-5"
						/>
					</svg>
					<span>System prompt attached</span>
				</button>
				<button
					type="button"
					class="system-injection-remove"
					onclick={() => {
						promptLibraryStore.clearPendingSystemComponent();
						showSystemPreview = false;
					}}
					aria-label="Remove system prompt">&times;</button
				>
			</div>
			{#if showSystemPreview}
				<div class="system-injection-preview">
					<pre>{promptLibraryStore.pendingSystemComponent}</pre>
				</div>
			{/if}
		</div>
	{/if}

	{#if showSlashOverlay && filteredPrompts.length > 0}
		<div class="slash-overlay" role="listbox" aria-label="Prompt suggestions">
			{#each filteredPrompts as prompt, i (prompt.id)}
				<button
					class="slash-item"
					class:slash-item-active={i === slashIndex}
					role="option"
					aria-selected={i === slashIndex}
					onclick={() => selectPrompt(prompt)}
					onmouseenter={() => {
						slashIndex = i;
					}}
				>
					<span class="slash-item-title">{prompt.title}</span>
					{#if prompt.variables.length > 0}
						<span class="slash-item-vars"
							>{prompt.variables.length} var{prompt.variables.length !== 1 ? 's' : ''}</span
						>
					{/if}
					<span class="slash-item-badge slash-badge-{prompt.visibility.toLowerCase()}">
						{prompt.visibility === 'PRIVATE'
							? 'Private'
							: prompt.visibility === 'PROJECT'
								? 'Project'
								: 'Org'}
					</span>
				</button>
			{/each}
		</div>
	{:else if showSlashOverlay && filteredPrompts.length === 0 && slashFilter}
		<div class="slash-overlay slash-empty">
			<span>No prompts match. Create one in the prompt library.</span>
		</div>
	{/if}

	<div class="composer-row">
		<div class="composer-input">
			{#if autocompleteStore.completion}
				<GhostText
					{value}
					completion={autocompleteStore.completion}
					scrollTop={textareaScrollTop}
				/>
			{/if}
			<textarea
				bind:this={textarea}
				bind:value
				class:has-ghost-text={!!autocompleteStore.completion}
				oninput={handleInput}
				onkeydown={handleKeydown}
				onpaste={handlePaste}
				onscroll={handleScroll}
				oncompositionstart={() => (composing = true)}
				oncompositionend={() => (composing = false)}
				{placeholder}
				{disabled}
				rows="1"
				enterkeyhint="send"
				autocapitalize="sentences"
				aria-label="Message input"></textarea>
		</div>
		<div class="composer-actions">
			<button
				type="button"
				class="web-search-btn"
				class:active={webSearchEnabled}
				onclick={() => {
					webSearchEnabled = !webSearchEnabled;
				}}
				disabled={isStreaming || disabled || sendPending}
				aria-label={webSearchEnabled ? 'Disable web search' : 'Enable web search'}
				aria-pressed={webSearchEnabled}
				title={webSearchEnabled ? 'Web search enabled' : 'Enable web search'}
			>
				<svg
					width="18"
					height="18"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<circle cx="12" cy="12" r="10" />
					<line x1="2" y1="12" x2="22" y2="12" />
					<path
						d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z"
					/>
				</svg>
			</button>
			<button
				type="button"
				class="attach-btn"
				onclick={openFilePicker}
				disabled={isStreaming || disabled || sendPending}
				aria-label="Attach files"
			>
				<svg
					width="18"
					height="18"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					aria-hidden="true"
				>
					<path
						d="M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.48"
					/>
				</svg>
			</button>
			{#if sttStore.isSupported && sttStore.recordingLimit}
				<MicButton
					maxDurationSeconds={sttStore.recordingLimit}
					onTranscript={handleTranscript}
					disabled={isStreaming || disabled || sendPending}
				/>
			{/if}
			{#if isStreaming}
				<button type="button" class="stop-btn" onclick={stop} aria-label="Stop generating">
					<svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
						<rect x="6" y="6" width="12" height="12" rx="2" />
					</svg>
				</button>
			{:else}
				<button
					bind:this={sendBtnEl}
					type="button"
					class="send-btn"
					onclick={send}
					disabled={!canSend}
					aria-label="Send message"
				>
					<svg
						width="16"
						height="16"
						viewBox="0 0 24 24"
						fill="none"
						stroke="currentColor"
						stroke-width="2"
						aria-hidden="true"
					>
						<line x1="22" y1="2" x2="11" y2="13" />
						<polygon points="22 2 15 22 11 13 2 9 22 2" />
					</svg>
				</button>
			{/if}
		</div>
	</div>
</div>

{#if showVariableForm && selectedPrompt}
	<div
		class="variable-form-overlay"
		role="dialog"
		aria-modal="true"
		aria-label="Fill in prompt variables"
		tabindex="-1"
		onkeydown={(e: KeyboardEvent) => {
			if (e.key === 'Escape') cancelVariableForm();
			if (e.key === 'Tab') {
				const overlay = e.currentTarget as HTMLElement;
				const focusable = overlay.querySelectorAll<HTMLElement>(
					'button, input, select, textarea, [tabindex]:not([tabindex="-1"])'
				);
				if (focusable.length === 0) {
					e.preventDefault();
					return;
				}
				const first = focusable[0];
				const last = focusable[focusable.length - 1];
				if (e.shiftKey && document.activeElement === first) {
					e.preventDefault();
					last.focus();
				} else if (!e.shiftKey && document.activeElement === last) {
					e.preventDefault();
					first.focus();
				}
			}
		}}
	>
		<div class="variable-form-panel">
			<header class="variable-form-header">
				<h3>{selectedPrompt.title}</h3>
				<button class="variable-form-close" onclick={cancelVariableForm} aria-label="Cancel"
					>&times;</button
				>
			</header>
			<form
				class="variable-form-body"
				onsubmit={(e) => {
					e.preventDefault();
					submitVariableForm();
				}}
			>
				{#each selectedPrompt.variables as variable (variable.name)}
					<div class="variable-form-field">
						<label for="var-{variable.name}">
							{variable.label ?? variable.name.replace(/_/g, ' ')}
						</label>
						{#if variable.description}
							<span class="variable-form-help">{variable.description}</span>
						{/if}
						<input
							id="var-{variable.name}"
							type="text"
							bind:value={variableValues[variable.name]}
							placeholder={variable.defaultValue ?? ''}
						/>
					</div>
				{/each}
				<div class="variable-form-actions">
					<button type="button" class="variable-form-cancel" onclick={cancelVariableForm}
						>Cancel</button
					>
					<button type="submit" class="variable-form-submit">Apply</button>
				</div>
			</form>
		</div>
	</div>
{/if}

<style>
	.edit-banner {
		display: flex;
		justify-content: space-between;
		align-items: center;
		padding: 0.5rem 1rem;
	}
	.edit-banner button {
		color: inherit;
		text-decoration: underline;
		cursor: pointer;
		min-height: 2.75rem;
	}
	.composer {
		display: flex;
		flex-direction: column;
		position: relative;
		min-width: 0;
	}

	.composer.disabled {
		opacity: var(--opacity-disabled);
	}

	.composer-row {
		display: flex;
		align-items: flex-end;
		gap: var(--space-1_5);
		padding: var(--space-1_5) var(--space-2);
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-xl);
		box-shadow: var(--shadow-sm);
		transition:
			border-color var(--duration-fast) var(--ease-out),
			box-shadow var(--duration-fast) var(--ease-out);
	}

	.composer-row:focus-within {
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.composer-input {
		flex: 1;
		min-width: 0;
		position: relative;
		overflow: hidden;
	}

	.file-input-hidden {
		position: absolute;
		width: 1px;
		height: 1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	textarea {
		width: 100%;
		min-height: var(--space-10);
		padding: var(--space-2_5) var(--space-2);
		border: 0;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--color-text-primary);
		font-family: var(--font-sans);
		font-size: var(--font-size-base);
		line-height: var(--line-height-normal);
		resize: none;
		overflow-y: auto;
	}

	textarea.has-ghost-text {
		position: relative;
		background: transparent;
		caret-color: var(--color-text-primary);
	}

	textarea::placeholder {
		color: var(--color-text-tertiary);
	}

	textarea:focus {
		outline: none;
		box-shadow: none;
	}

	.composer-actions {
		display: flex;
		align-items: center;
		gap: var(--space-1);
		flex-shrink: 0;
		padding-bottom: var(--space-0_5);
	}

	.attach-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.attach-btn:hover:not(:disabled) {
		color: var(--color-text-primary);
		background: var(--color-surface-sunken);
	}

	.attach-btn:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.attach-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.web-search-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-secondary);
		cursor: pointer;
		transition:
			color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.web-search-btn:hover:not(:disabled) {
		color: var(--color-text-primary);
		background: var(--color-surface-sunken);
	}

	.web-search-btn.active {
		color: var(--color-accent-base);
	}

	.web-search-btn.active:hover:not(:disabled) {
		color: var(--color-accent-hover);
		background: var(--color-surface-sunken);
	}

	.web-search-btn:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.web-search-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.send-btn,
	.stop-btn {
		display: flex;
		align-items: center;
		justify-content: center;
		width: var(--space-10);
		height: var(--space-10);
		border: none;
		border-radius: var(--radius-full);
		cursor: pointer;
		transition:
			background-color var(--duration-fast) var(--ease-out),
			opacity var(--duration-fast) var(--ease-out);
	}

	.send-btn {
		background: var(--color-accent-base);
		color: var(--color-accent-text);
	}

	.send-btn:hover:not(:disabled) {
		background: var(--color-accent-hover);
	}

	.send-btn:active:not(:disabled) {
		background: var(--color-accent-active);
	}

	.send-btn:disabled {
		opacity: var(--opacity-disabled);
		cursor: not-allowed;
	}

	.send-btn:focus-visible,
	.stop-btn:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.stop-btn {
		background: var(--color-interactive-destructive);
		color: var(--color-accent-text);
	}

	.stop-btn:hover {
		background: var(--color-interactive-destructive-hover);
	}

	.stop-btn:active {
		background: var(--color-interactive-destructive-active);
	}

	.send-btn:global(.shake) {
		animation: shake 200ms var(--ease-out);
	}

	@keyframes shake {
		0%,
		100% {
			transform: translateX(0);
		}
		16.67% {
			transform: translateX(3px);
		}
		33.33% {
			transform: translateX(-3px);
		}
		50% {
			transform: translateX(3px);
		}
		66.67% {
			transform: translateX(-3px);
		}
		83.33% {
			transform: translateX(3px);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.send-btn:global(.shake) {
			animation: none;
		}
	}

	/* Slash-command overlay */
	.slash-overlay {
		position: absolute;
		left: 0;
		right: 0;
		bottom: calc(100% + var(--space-2));
		z-index: var(--z-dropdown);
		max-height: min(20rem, 45dvh);
		overflow-y: auto;
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		background: var(--color-surface-elevated);
	}

	.slash-empty {
		padding: var(--space-3) var(--space-4);
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
	}

	.slash-item {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
		padding: var(--space-2) var(--space-4);
		border: none;
		background: transparent;
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
		text-align: left;
		cursor: pointer;
	}

	.slash-item:hover,
	.slash-item-active {
		background: var(--color-surface-sunken);
	}

	.slash-item-title {
		flex: 1;
		font-weight: 500;
	}

	.slash-item-vars {
		font-size: 0.6875rem;
		color: var(--color-text-tertiary);
	}

	.slash-item-badge {
		font-size: 0.625rem;
		font-weight: 500;
		padding: 1px 6px;
		border-radius: var(--radius-full);
	}

	.slash-badge-private {
		background: var(--color-surface-sunken);
		color: var(--color-text-secondary);
	}

	.slash-badge-project {
		background: oklch(0.92 0.04 200);
		color: oklch(0.35 0.08 200);
	}

	:global(:root.dark) .slash-badge-project {
		background: oklch(0.28 0.04 200);
		color: oklch(0.78 0.06 200);
	}

	.slash-badge-tenant {
		background: oklch(0.92 0.06 250);
		color: oklch(0.35 0.1 250);
	}

	:global(:root.dark) .slash-badge-tenant {
		background: oklch(0.28 0.06 250);
		color: oklch(0.78 0.08 250);
	}

	/* System injection indicator */
	.system-injection-indicator {
		padding: var(--space-1) var(--space-4);
	}

	.system-injection-badge {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		padding: var(--space-1) var(--space-2);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-secondary);
		font-size: var(--font-size-xs);
		cursor: pointer;
	}

	.system-injection-toggle {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
		padding: 0;
		border: 0;
		background: transparent;
		color: inherit;
		font: inherit;
		cursor: pointer;
	}
	.system-injection-toggle:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.system-injection-badge:hover {
		background: var(--color-surface-sunken);
	}

	.system-injection-remove {
		display: inline-flex;
		align-items: center;
		justify-content: center;
		width: var(--space-8);
		height: var(--space-8);
		border: none;
		border-radius: var(--radius-full);
		background: transparent;
		color: var(--color-text-disabled);
		font-size: var(--font-size-sm);
		cursor: pointer;
		line-height: 1;
	}

	.system-injection-remove:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.system-injection-remove:hover {
		color: var(--color-text-primary);
	}

	.system-injection-preview {
		margin-top: var(--space-1);
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-sunken);
		max-height: 10rem;
		overflow-y: auto;
	}

	.system-injection-preview pre {
		margin: 0;
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		white-space: pre-wrap;
		word-break: break-word;
	}

	/* Variable form */
	.variable-form-overlay {
		position: fixed;
		inset: 0;
		z-index: var(--z-modal);
		display: flex;
		align-items: center;
		justify-content: center;
		background: var(--color-overlay);
	}

	.variable-form-panel {
		width: min(28rem, calc(100vw - 2rem));
		max-height: calc(100vh - 2rem);
		overflow-y: auto;
		background: var(--color-surface);
		border-radius: var(--radius-lg);
		border: 1px solid var(--color-border-default);
		box-shadow: 0 20px 60px oklch(0 0 0 / 0.2);
	}

	.variable-form-header {
		display: flex;
		align-items: center;
		justify-content: space-between;
		padding: var(--space-3) var(--space-4);
		border-bottom: 1px solid var(--color-border-default);
	}

	.variable-form-header h3 {
		font-size: var(--font-size-base);
		font-weight: 600;
		color: var(--color-text-primary);
		margin: 0;
	}

	.variable-form-close {
		width: var(--space-10);
		height: var(--space-10);
		display: flex;
		align-items: center;
		justify-content: center;
		border: none;
		background: transparent;
		color: var(--color-text-secondary);
		font-size: var(--font-size-lg);
		cursor: pointer;
		border-radius: var(--radius-sm);
	}

	.variable-form-close:hover {
		background: var(--color-surface-elevated);
	}

	.variable-form-body {
		padding: var(--space-4);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.variable-form-field {
		display: flex;
		flex-direction: column;
		gap: var(--space-0_5);
	}

	.variable-form-field label {
		font-size: var(--font-size-sm);
		font-weight: 500;
		color: var(--color-text-secondary);
		text-transform: capitalize;
	}

	.variable-form-help {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.variable-form-field input {
		padding: var(--space-2) var(--space-3);
		border: 1px solid var(--color-border-default);
		border-radius: var(--radius-md);
		background: var(--color-surface-elevated);
		color: var(--color-text-primary);
		font-size: var(--font-size-sm);
	}

	.variable-form-field input:focus {
		outline: none;
		border-color: var(--color-border-focus);
		box-shadow: 0 0 0 1px var(--color-border-focus);
	}

	.variable-form-actions {
		display: flex;
		justify-content: flex-end;
		gap: var(--space-2);
		padding-top: var(--space-2);
		border-top: 1px solid var(--color-border-default);
	}

	.variable-form-cancel,
	.variable-form-submit {
		padding: var(--space-2) var(--space-4);
		border-radius: var(--radius-md);
		font-size: var(--font-size-sm);
		font-weight: 500;
		cursor: pointer;
	}

	.variable-form-cancel {
		border: 1px solid var(--color-border-default);
		background: transparent;
		color: var(--color-text-secondary);
	}

	.variable-form-cancel:hover {
		background: var(--color-surface-elevated);
	}

	.variable-form-submit {
		border: none;
		background: var(--color-accent-base);
		color: var(--color-accent-text);
	}

	.variable-form-submit:hover {
		background: var(--color-accent-hover);
	}

	@media (max-width: 767px) {
		.composer-row {
			padding: var(--space-1_5);
			flex-wrap: wrap;
		}
		.composer-input {
			flex-basis: 10rem;
		}
		.composer-actions {
			margin-inline-start: auto;
		}
		.attach-btn,
		.web-search-btn,
		.send-btn,
		.stop-btn {
			width: var(--space-10);
			height: var(--space-10);
		}
	}
</style>
