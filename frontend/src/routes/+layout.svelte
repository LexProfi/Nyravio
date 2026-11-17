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
	import '../app.css';
	import favicon from '#lib/assets/favicon.svg';
	import { Toaster } from 'svelte-sonner';
	import Spinner from '#lib/components/Spinner.svelte';
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';
	import { displaySettingsStore } from '#lib/stores/displaySettings.svelte.ts';
	import { fontScaleStore } from '#lib/stores/fontScale.svelte.ts';
	import { onMount } from 'svelte';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();
	let ready = $state(false);

	onMount(() => {
		themeStore.initialize();
		breakpointStore.initialize();
		reducedMotionStore.initialize();
		displaySettingsStore.initialize();
		fontScaleStore.initialize();
		ready = true;

		if ('serviceWorker' in navigator) {
			navigator.serviceWorker.register('/sw.js').catch(() => {
				// SW registration failed — offline shell unavailable, non-critical
			});
		}

		// Global safety net — catch promise rejections that escape try/catch
		// blocks in stores and async handlers. Without this, failed background
		// API calls or store operations can silently disappear.
		function onUnhandledRejection(event: PromiseRejectionEvent): void {
			console.error('[nyravio] Unhandled promise rejection:', event.reason);
		}
		window.addEventListener('unhandledrejection', onUnhandledRejection);
		return () => window.removeEventListener('unhandledrejection', onUnhandledRejection);
	});
</script>

<svelte:head>
	<link rel="icon" href={favicon} />
	<title>Nyravio</title>
</svelte:head>

<Toaster
	richColors
	position="top-right"
	visibleToasts={3}
	duration={5000}
	theme={themeStore.resolved}
	toastOptions={{
		style: `font-family: var(--font-sans); font-size: var(--font-size-sm);`
	}}
/>

{#if ready}
	{@render children()}
{:else}
	<div class="loading-screen">
		<Spinner size="lg" />
	</div>
{/if}

<style>
	.loading-screen {
		display: flex;
		align-items: center;
		justify-content: center;
		min-height: 100vh;
		background-color: var(--color-bg);
	}
</style>
