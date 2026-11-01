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
	import Spinner from './Spinner.svelte';

	interface Props {
		disabled?: boolean;
		uploading?: boolean;
		ondrop: (files: File[]) => void;
	}

	let { disabled = false, uploading = false, ondrop }: Props = $props();

	let isDragOver = $state(false);
	let fileInputRef: HTMLInputElement | undefined = $state(undefined);

	function handleDragEnter(e: DragEvent) {
		e.preventDefault();
		if (disabled) return;
		isDragOver = true;
	}

	function handleDragOver(e: DragEvent) {
		e.preventDefault();
	}

	function handleDragLeave(e: DragEvent) {
		if (e.relatedTarget && (e.currentTarget as HTMLElement).contains(e.relatedTarget as Node)) {
			return;
		}
		isDragOver = false;
	}

	function handleDrop(e: DragEvent) {
		e.preventDefault();
		isDragOver = false;
		if (disabled || !e.dataTransfer?.files.length) return;
		ondrop([...e.dataTransfer.files]);
	}

	function handleClick() {
		if (disabled) return;
		fileInputRef?.click();
	}

	function handleFileChange(e: Event) {
		const input = e.target as HTMLInputElement;
		if (!input.files?.length) return;
		ondrop([...input.files]);
		input.value = '';
	}

	function handleKeyDown(e: KeyboardEvent) {
		if (e.key === 'Enter' || e.key === ' ') {
			e.preventDefault();
			handleClick();
		}
	}
</script>

<div
	class="dropzone"
	class:dropzone-active={isDragOver && !disabled}
	class:dropzone-disabled={disabled}
	role="button"
	tabindex={disabled ? -1 : 0}
	aria-label="Drop files here or click to browse"
	aria-disabled={disabled}
	ondragenter={handleDragEnter}
	ondragover={handleDragOver}
	ondragleave={handleDragLeave}
	ondrop={handleDrop}
	onclick={handleClick}
	onkeydown={handleKeyDown}
>
	<input
		type="file"
		multiple
		class="dropzone-input"
		bind:this={fileInputRef}
		onchange={handleFileChange}
		tabindex={-1}
		aria-hidden="true"
	/>

	{#if uploading}
		<Spinner size="md" />
	{:else}
		<svg
			class="dropzone-icon"
			width="32"
			height="32"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="1.5"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<polyline points="16 16 12 12 8 16" />
			<line x1="12" y1="12" x2="12" y2="21" />
			<path d="M20.39 18.39A5 5 0 0 0 18 9h-1.26A8 8 0 1 0 3 16.3" />
			<polyline points="16 16 12 12 8 16" />
		</svg>
		<span class="dropzone-text">Drop files here or click to browse</span>
	{/if}
</div>

<style>
	.dropzone {
		display: flex;
		flex-direction: column;
		align-items: center;
		justify-content: center;
		gap: var(--space-2);
		padding: var(--space-8);
		border: 2px dashed var(--color-border-default);
		border-radius: var(--radius-lg);
		background: var(--color-surface);
		cursor: pointer;
		transition:
			border-color var(--duration-fast) var(--ease-out),
			background-color var(--duration-fast) var(--ease-out);
	}

	.dropzone:hover:not(.dropzone-disabled) {
		border-color: var(--color-border-focus);
	}

	.dropzone:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: 2px;
	}

	.dropzone-active {
		border-style: solid;
		border-color: var(--color-accent-base);
		background: var(--color-accent-subtle-bg);
	}

	.dropzone-disabled {
		opacity: 0.5;
		cursor: not-allowed;
	}

	.dropzone-input {
		position: absolute;
		width: 1px;
		height: 1px;
		padding: 0;
		margin: -1px;
		overflow: hidden;
		clip: rect(0, 0, 0, 0);
		white-space: nowrap;
		border: 0;
	}

	.dropzone-icon {
		color: var(--color-text-disabled);
	}

	.dropzone-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
	}

	@media (prefers-reduced-motion: reduce) {
		.dropzone {
			transition: none;
		}
	}
</style>
