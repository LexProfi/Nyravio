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
	import { isImageType, type FileAttachment } from '#lib/upload/types.ts';
	import FileChip from './FileChip.svelte';
	import ImageThumbnail from './ImageThumbnail.svelte';

	let {
		files,
		onremove,
		onretry
	}: {
		files: FileAttachment[];
		onremove: (localId: string) => void;
		onretry: (localId: string) => void;
	} = $props();
</script>

{#if files.length > 0}
	<div class="attachment-strip" role="list" aria-label="Attached files">
		{#each files as attachment (attachment.localId)}
			{#if isImageType(attachment.contentType)}
				<ImageThumbnail {attachment} {onremove} />
			{:else}
				<FileChip {attachment} {onremove} {onretry} />
			{/if}
		{/each}
	</div>
{/if}

<style>
	.attachment-strip {
		display: flex;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-4) 0;
		overflow-x: auto;
		overflow-y: hidden;
		scrollbar-width: thin;
	}

	.attachment-strip::-webkit-scrollbar {
		height: 4px;
	}

	.attachment-strip::-webkit-scrollbar-thumb {
		background: var(--color-border-subtle);
		border-radius: var(--radius-full);
	}
</style>
