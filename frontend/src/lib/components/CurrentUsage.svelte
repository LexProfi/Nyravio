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
	import ContextUsageIndicator from './ContextUsageIndicator.svelte';
	import { modelStore } from '#lib/model/store.svelte.ts';
	import { chatStore } from '#lib/chat/store.svelte.ts';
	let { compact = false }: { compact?: boolean } = $props();
	const contextWindow = $derived.by(() => {
		if (modelStore.selectedModel) return modelStore.selectedModel.contextWindow;
		if (modelStore.isAutoMode && modelStore.autoResolvedModelId) {
			const resolved = modelStore.models.find((m) => m.id === modelStore.autoResolvedModelId);
			if (resolved) return resolved.contextWindow;
		}
		if (modelStore.personalDefaultModel) return modelStore.personalDefaultModel.contextWindow;
		return modelStore.defaultModel?.contextWindow ?? null;
	});
</script>

<ContextUsageIndicator usage={chatStore.lastUsage} {contextWindow} {compact} />
