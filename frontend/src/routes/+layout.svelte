<!-- Copyright 2026 Aleksandr Listopad -->
<!-- SPDX-License-Identifier: Apache-2.0 -->
<script lang="ts">
	import '../app.css';
	import favicon from '#lib/assets/favicon.svg';
	import { Toaster } from 'svelte-sonner';
	import Spinner from '#lib/components/Spinner.svelte';
	import { themeStore } from '#lib/theme/store.svelte.ts';
	import { authService } from '#lib/auth/service.svelte.ts';
	import { breakpointStore } from '#lib/stores/breakpoint.svelte.ts';
	import { onMount } from 'svelte';
	import type { LayoutProps } from './$types';

	let { children }: LayoutProps = $props();
	let ready = $state(false);

	onMount(async () => {
		themeStore.initialize();
		breakpointStore.initialize();
		await authService.initialize();
		ready = true;
	});
</script>

<svelte:head>
	<link rel="icon" href={favicon} />
	<title>Nyravio</title>
</svelte:head>

<Toaster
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
