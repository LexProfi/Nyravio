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
	import { onMount } from 'svelte';
	import { toast } from 'svelte-sonner';
	import { adminApi } from '#lib/admin/api.ts';
	import type { TelemetryResponse, TelemetryRecord } from '#lib/admin/types.ts';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	let data = $state<TelemetryResponse | null>(null);
	let loading = $state(true);
	let error = $state('');
	let groupByModel = $state(false);
	let limit = $state(20);

	const records = $derived.by<TelemetryRecord[]>(() => {
		if (!data) return [];
		if (groupByModel && data.groupedByModel) {
			return Object.values(data.groupedByModel).flat();
		}
		return data.records ?? [];
	});

	const modelGroups = $derived.by<[string, TelemetryRecord[]][]>(() => {
		if (!data?.groupedByModel) return [];
		return Object.entries(data.groupedByModel);
	});

	onMount(() => {
		loadTelemetry();
	});

	async function loadTelemetry() {
		loading = true;
		error = '';
		try {
			data = await adminApi.getTelemetry({ limit, groupByModel });
		} catch (err) {
			error = err instanceof Error ? err.message : 'Failed to load telemetry';
		} finally {
			loading = false;
		}
	}

	function handleRefresh() {
		loadTelemetry();
	}

	function handleGroupToggle() {
		groupByModel = !groupByModel;
		loadTelemetry();
	}

	function formatTime(epochMs: number): string {
		return new Date(epochMs).toLocaleString();
	}

	function formatDuration(ms: number): string {
		if (ms < 1000) return `${ms}ms`;
		return `${(ms / 1000).toFixed(1)}s`;
	}

	function formatPercent(ratio: number): string {
		return `${(ratio * 100).toFixed(1)}%`;
	}

	function pressureColor(mode: string): string {
		if (mode === 'NORMAL') return 'var(--color-feedback-success-fg)';
		if (mode === 'SOFT_COMPRESSION') return 'var(--color-feedback-warning-fg)';
		return 'var(--color-feedback-error-fg)';
	}
</script>

<div class="telemetry-section">
	<div class="section-toolbar">
		<label class="toggle-label">
			<input type="checkbox" checked={groupByModel} onchange={handleGroupToggle} />
			<span>Group by model</span>
		</label>
		<Button variant="secondary" size="sm" onclick={handleRefresh} disabled={loading}>
			Refresh
		</Button>
	</div>

	{#if loading}
		<div class="loading-state"><Spinner size="md" /></div>
	{:else if error}
		<div class="error-state">
			<p>{error}</p>
			<Button variant="secondary" size="sm" onclick={handleRefresh}>Retry</Button>
		</div>
	{:else if data}
		<div class="status-bar">
			<span class="status-badge" class:enabled={data.enabled} class:disabled={!data.enabled}>
				Context engine: {data.enabled ? 'Enabled' : 'Disabled'}
			</span>
			<span class="record-count">{records.length} record{records.length !== 1 ? 's' : ''}</span>
		</div>

		{#if groupByModel && modelGroups.length > 0}
			{#each modelGroups as [model, recs] (model)}
				<div class="model-group">
					<h4 class="model-name">{model}</h4>
					<div class="records-table-wrapper">
						{@render recordsTable(recs)}
					</div>
				</div>
			{/each}
		{:else if records.length > 0}
			<div class="records-table-wrapper">
				{@render recordsTable(records)}
			</div>
		{:else}
			<p class="empty-text">No telemetry records available.</p>
		{/if}
	{/if}
</div>

{#snippet recordsTable(items: TelemetryRecord[])}
	<table class="records-table">
		<thead>
			<tr>
				<th>Time</th>
				<th>Model</th>
				<th>Tokens</th>
				<th>Utilization</th>
				<th>Pressure</th>
				<th>Duration</th>
			</tr>
		</thead>
		<tbody>
			{#each items as record (record.correlationId)}
				<tr>
					<td class="cell-time">{formatTime(record.timestampEpochMillis)}</td>
					<td class="cell-model">{record.normalizedModelId}</td>
					<td class="cell-num">{record.totalPromptTokens.toLocaleString()}</td>
					<td class="cell-num">{formatPercent(record.utilizationRatio)}</td>
					<td>
						<span class="pressure-badge" style="color: {pressureColor(record.pressureMode)}">
							{record.pressureMode.replace(/_/g, ' ')}
						</span>
					</td>
					<td class="cell-num">{formatDuration(record.assemblyDurationMillis)}</td>
				</tr>
			{/each}
		</tbody>
	</table>
{/snippet}

<style>
	.telemetry-section {
		display: flex;
		flex-direction: column;
		gap: var(--space-4);
	}

	.section-toolbar {
		display: flex;
		align-items: center;
		justify-content: space-between;
	}

	.toggle-label {
		display: flex;
		align-items: center;
		gap: var(--space-2);
		font-size: var(--font-size-sm);
		color: var(--color-text-secondary);
		cursor: pointer;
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

	.status-bar {
		display: flex;
		align-items: center;
		gap: var(--space-3);
	}

	.status-badge {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		padding: var(--space-0_5) var(--space-2);
		border-radius: var(--radius-sm);
	}

	.status-badge.enabled {
		background: var(--color-feedback-success-bg);
		color: var(--color-feedback-success-fg);
	}

	.status-badge.disabled {
		background: var(--color-feedback-error-bg);
		color: var(--color-feedback-error-fg);
	}

	.record-count {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.model-group {
		border: 1px solid var(--color-border-subtle);
		border-radius: var(--radius-md);
		padding: var(--space-3);
	}

	.model-name {
		font-size: var(--font-size-sm);
		font-weight: var(--font-weight-medium);
		color: var(--color-text-primary);
		margin: 0 0 var(--space-2);
	}

	.records-table-wrapper {
		overflow-x: auto;
	}

	.records-table {
		width: 100%;
		border-collapse: collapse;
		font-size: var(--font-size-xs);
	}

	.records-table th {
		text-align: left;
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		padding: var(--space-1_5) var(--space-2);
		border-bottom: 1px solid var(--color-border-subtle);
		white-space: nowrap;
	}

	.records-table td {
		padding: var(--space-1_5) var(--space-2);
		color: var(--color-text-primary);
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.records-table tbody tr:last-child td {
		border-bottom: none;
	}

	.cell-time {
		white-space: nowrap;
		color: var(--color-text-secondary);
	}

	.cell-model {
		font-family: var(--font-mono);
		color: var(--color-text-secondary);
	}

	.cell-num {
		font-variant-numeric: tabular-nums;
		text-align: right;
	}

	.pressure-badge {
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		text-transform: lowercase;
	}

	.empty-text {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
	}
</style>
