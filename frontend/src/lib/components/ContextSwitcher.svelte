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
	import { goto } from '$app/navigation';
	import { untrack } from 'svelte';
	import { fly, fade } from 'svelte/transition';
	import { projectStore } from '#lib/projects/store.svelte.ts';
	import { reducedMotionStore } from '#lib/stores/reducedMotion.svelte.ts';

	let {
		initiallyOpen = false,
		onnewproject,
		onpersonal,
		onprojectselect
	}: {
		initiallyOpen?: boolean;
		onnewproject: () => void;
		onpersonal?: () => void;
		onprojectselect?: (projectId: string) => void;
	} = $props();

	let isOpen = $state(untrack(() => initiallyOpen));
	let dropdownRef: HTMLDivElement | undefined = $state(undefined);
	let triggerRef: HTMLButtonElement | undefined = $state(undefined);
	let focusedIndex = $state(untrack(() => (initiallyOpen ? 0 : -1)));

	const transitionDuration = $derived(reducedMotionStore.active ? 0 : 150);
	const currentLabel = $derived(
		projectStore.activeContext.type === 'project'
			? projectStore.activeContext.projectName
			: 'Nyravio'
	);

	const activeProjects = $derived(projectStore.projects.filter((p) => !p.archived));

	const itemCount = $derived(activeProjects.length + 3);

	function toggle() {
		isOpen = !isOpen;
		if (isOpen) {
			focusedIndex = -1;
		}
	}

	function close() {
		isOpen = false;
		focusedIndex = -1;
		triggerRef?.focus();
	}

	function selectPersonal() {
		onpersonal?.();
		close();
	}

	function selectProject(project: { id: string; name: string }) {
		onprojectselect?.(project.id);
		close();
	}

	function handleNewProject() {
		close();
		onnewproject();
	}

	$effect(() => {
		if (!isOpen) return;
		function handleClickOutside(e: MouseEvent) {
			const target = e.target as Node;
			if (
				dropdownRef &&
				!dropdownRef.contains(target) &&
				triggerRef &&
				!triggerRef.contains(target)
			) {
				close();
			}
		}
		document.addEventListener('mousedown', handleClickOutside);
		return () => document.removeEventListener('mousedown', handleClickOutside);
	});

	function handleTriggerKeydown(e: KeyboardEvent) {
		if (isOpen && e.key === 'Escape') {
			handleDropdownKeydown(e);
			return;
		}
		if (e.key === 'ArrowDown' || e.key === 'Enter' || e.key === ' ') {
			e.preventDefault();
			if (!isOpen) {
				isOpen = true;
			}
			focusedIndex = 0;
		}
	}

	function handleDropdownKeydown(e: KeyboardEvent) {
		switch (e.key) {
			case 'Escape':
				e.stopPropagation();
				e.preventDefault();
				close();
				break;
			case 'ArrowDown':
				e.preventDefault();
				focusedIndex = (focusedIndex + 1) % itemCount;
				break;
			case 'ArrowUp':
				e.preventDefault();
				focusedIndex = focusedIndex <= 0 ? itemCount - 1 : focusedIndex - 1;
				break;
			case 'Enter':
				e.preventDefault();
				if (focusedIndex >= 0) activateItem(focusedIndex);
				break;
		}
	}

	function activateItem(index: number) {
		if (index === 0) {
			selectPersonal();
		} else if (index <= activeProjects.length) {
			const project = activeProjects[index - 1];
			selectProject(project);
		} else if (index === itemCount - 2) {
			close();
			goto('/projects');
		} else {
			handleNewProject();
		}
	}

	$effect(() => {
		if (!isOpen || !dropdownRef) return;
		if (focusedIndex < 0) {
			dropdownRef.focus();
			return;
		}
		const items = dropdownRef.querySelectorAll<HTMLElement>('[role="option"], .dropdown-action');
		items[focusedIndex]?.focus();
	});
</script>

<div class="context-switcher">
	<button
		class="switcher-trigger"
		bind:this={triggerRef}
		onclick={toggle}
		onkeydown={handleTriggerKeydown}
		aria-haspopup="listbox"
		aria-expanded={isOpen}
	>
		{#if projectStore.activeContext.type === 'personal'}
			<svg class="trigger-logo" width="22" height="22" viewBox="0 0 32 32" aria-hidden="true">
				<rect width="32" height="32" rx="7" fill="var(--color-accent-emphasis)" />
				<path
					d="M10 22V10l12 12V10"
					stroke="#fff"
					stroke-width="2.5"
					stroke-linecap="round"
					stroke-linejoin="round"
					fill="none"
				/>
			</svg>
		{/if}
		<span class="trigger-label" title={currentLabel}>{currentLabel}</span>
		<svg
			class="trigger-chevron"
			class:open={isOpen}
			width="16"
			height="16"
			viewBox="0 0 24 24"
			fill="none"
			stroke="currentColor"
			stroke-width="2"
			stroke-linecap="round"
			stroke-linejoin="round"
			aria-hidden="true"
		>
			<path d="m6 9 6 6 6-6" />
		</svg>
	</button>

	{#if isOpen}
		<div
			class="dropdown-backdrop"
			in:fade={{ duration: transitionDuration }}
			aria-hidden="true"
		></div>
		<div
			class="dropdown"
			bind:this={dropdownRef}
			role="listbox"
			aria-label="Workspace context"
			tabindex="-1"
			onkeydown={handleDropdownKeydown}
			in:fly={{ y: -4, duration: transitionDuration }}
		>
			<button
				class="dropdown-item"
				class:active={projectStore.activeContext.type === 'personal'}
				class:focused={focusedIndex === 0}
				role="option"
				aria-selected={projectStore.activeContext.type === 'personal'}
				tabindex="-1"
				onclick={selectPersonal}
				onmouseenter={() => (focusedIndex = 0)}
			>
				<svg
					class="dropdown-icon"
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8" />
					<path
						d="M3 10a2 2 0 0 1 .709-1.528l7-5.999a2 2 0 0 1 2.582 0l7 5.999A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
					/>
				</svg>
				<span class="dropdown-label">Personal</span>
			</button>

			{#if activeProjects.length > 0}
				<div class="dropdown-divider" role="separator"></div>
				{#each activeProjects as project, i (project.id)}
					<button
						class="dropdown-item"
						class:active={projectStore.activeContext.type === 'project' &&
							projectStore.activeContext.projectId === project.id}
						class:focused={focusedIndex === i + 1}
						role="option"
						aria-selected={projectStore.activeContext.type === 'project' &&
							projectStore.activeContext.projectId === project.id}
						tabindex="-1"
						onclick={() => selectProject(project)}
						onmouseenter={() => (focusedIndex = i + 1)}
					>
						<svg
							class="dropdown-icon"
							width="16"
							height="16"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
							stroke-linejoin="round"
							aria-hidden="true"
						>
							<path
								d="M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z"
							/>
						</svg>
						<span class="dropdown-label" title={project.name}>{project.name}</span>
					</button>
				{/each}
			{/if}

			<div class="dropdown-divider" role="separator"></div>
			<button
				class="dropdown-action"
				class:focused={focusedIndex === itemCount - 2}
				tabindex="-1"
				onclick={() => activateItem(itemCount - 2)}
				onmouseenter={() => (focusedIndex = itemCount - 2)}>Browse projects</button
			>
			<button
				class="dropdown-action"
				class:focused={focusedIndex === itemCount - 1}
				tabindex="-1"
				onclick={handleNewProject}
				onmouseenter={() => (focusedIndex = itemCount - 1)}
			>
				<svg
					class="dropdown-icon"
					width="16"
					height="16"
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
					stroke-linejoin="round"
					aria-hidden="true"
				>
					<path d="M5 12h14" />
					<path d="M12 5v14" />
				</svg>
				<span class="dropdown-label">New project</span>
			</button>
		</div>
	{/if}
</div>

<style>
	.context-switcher {
		position: relative;
	}

	.switcher-trigger {
		display: flex;
		align-items: center;
		gap: var(--space-1_5);
		padding: var(--space-1) var(--space-2);
		border: none;
		background: none;
		cursor: pointer;
		border-radius: var(--radius-md);
		transition: background-color var(--duration-fast) var(--ease-out);
		max-width: 100%;
	}

	.switcher-trigger:hover {
		background-color: var(--color-state-hover-bg);
	}

	.switcher-trigger:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.trigger-logo {
		flex-shrink: 0;
	}

	.trigger-label {
		font-size: var(--font-size-lg);
		font-weight: var(--font-weight-semibold);
		color: var(--color-text-primary);
		letter-spacing: var(--tracking-tighter);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
		max-width: 180px;
	}

	.trigger-chevron {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.trigger-chevron.open {
		transform: rotate(180deg);
	}

	.dropdown-backdrop {
		position: fixed;
		inset: 0;
		z-index: calc(var(--z-dropdown) - 1);
	}

	.dropdown {
		position: absolute;
		top: calc(100% + var(--space-1));
		left: 0;
		min-width: 220px;
		max-width: 260px;
		max-height: 360px;
		overflow-y: auto;
		background: var(--color-surface-elevated);
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-lg);
		box-shadow: var(--shadow-lg);
		z-index: var(--z-dropdown);
		padding: var(--space-1);
	}

	.dropdown:focus {
		outline: none;
	}

	.dropdown-item {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border: none;
		background: none;
		border-radius: var(--radius-md);
		cursor: pointer;
		width: 100%;
		min-height: var(--space-9);
		font-family: var(--font-sans);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.dropdown-item:hover,
	.dropdown-item.focused {
		background: var(--color-state-hover-bg);
	}

	.dropdown-item.active {
		background: var(--color-state-selected-bg);
	}

	.dropdown-item:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	.dropdown-icon {
		flex-shrink: 0;
		color: var(--color-text-tertiary);
	}

	.dropdown-item.active .dropdown-icon {
		color: var(--color-accent);
	}

	.dropdown-label {
		font-size: var(--font-size-sm);
		color: var(--color-text-primary);
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.dropdown-divider {
		height: 1px;
		background: var(--color-border-subtle);
		margin: var(--space-1) var(--space-2);
	}

	.dropdown-action {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		padding: var(--space-2) var(--space-3);
		border: none;
		background: none;
		border-radius: var(--radius-md);
		cursor: pointer;
		width: 100%;
		min-height: var(--space-9);
		font-family: var(--font-sans);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.dropdown-action:hover,
	.dropdown-action.focused {
		background: var(--color-state-hover-bg);
		color: var(--color-text-primary);
	}

	.dropdown-action:focus-visible {
		outline: 2px solid var(--color-border-focus);
		outline-offset: -2px;
	}

	@media (prefers-reduced-motion: reduce) {
		.switcher-trigger,
		.trigger-chevron,
		.dropdown-item,
		.dropdown-action {
			transition: none;
		}
	}
</style>
