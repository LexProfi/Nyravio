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
	import { chatStore } from '#lib/chat/store.svelte.ts';
	import { modelStore } from '#lib/model/store.svelte.ts';
	let { compact = false }: { compact?: boolean } = $props();
</script>

<ContextUsageIndicator
	usage={chatStore.lastUsage}
	contextWindow={chatStore.usageModel?.window ?? null}
	modelName={modelStore.models.find((m) => m.id === chatStore.usageModel?.id)?.displayName ??
		chatStore.usageModel?.name}
	{compact}
/>
