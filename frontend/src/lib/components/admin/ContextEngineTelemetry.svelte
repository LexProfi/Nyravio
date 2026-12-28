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
	import { adminApi } from '#lib/admin/api.ts';
	import type {
		TelemetryResponse,
		TelemetryRecord,
		ClassDecision,
		PressureMode
	} from '#lib/admin/types.ts';
	import { SvelteSet } from 'svelte/reactivity';
	import Spinner from '../Spinner.svelte';
	import Button from '../Button.svelte';

	import type { AdminCatalogs } from '#lib/admin/catalogs.ts';
	let { catalogs }: { catalogs?: AdminCatalogs } = $props();
	const names = $derived(new Map(catalogs?.models.items.map((m) => [m.id, m.displayName])));
	const FETCH_LIMIT = 20;

	const CLASS_LABELS: Record<string, string> = {
		BASE_INSTRUCTIONS: 'Base instructions',
		RUNTIME_NOTES: 'Runtime notes',
		TOOL_DESCRIPTIONS: 'Tool descriptions',
		DURABLE_USER_FACTS: 'User facts',
		CONDENSED_HISTORY: 'Condensed history',
		PRIOR_EXCERPTS: 'Prior excerpts',
		RETRIEVED_KNOWLEDGE: 'Retrieved knowledge',
		REFERENCED_TURNS: 'Referenced turns',
		MULTIMODAL_CONTENT: 'Multimodal',
		RECENT_RAW_HISTORY: 'Recent history',
		TOOL_RESOURCES: 'Tool resources',
		CURRENT_INTERACTION: 'Current interaction'
	};

	const PRESSURE_LABELS: Record<PressureMode, string> = {
		NORMAL: 'Normal',
		SOFT_COMPRESSION: 'Soft compression',
		HARD_COMPRESSION: 'Hard compression',
		EMERGENCY: 'Emergency'
	};

	let data = $state<TelemetryResponse | null>(null);
	let loading = $state(true);
	let error = $state('');
	let groupByModel = $state(false);
	let expandedRows = new SvelteSet<string>();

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
		void catalogs?.models.ensure();
		loadTelemetry();
	});

	async function loadTelemetry() {
		loading = true;
		error = '';
		try {
			data = await adminApi.getTelemetry({ limit: FETCH_LIMIT, groupByModel });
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
		expandedRows.clear();
		loadTelemetry();
	}

	function toggleRow(id: string) {
		if (expandedRows.has(id)) {
			expandedRows.delete(id);
		} else {
			expandedRows.add(id);
		}
	}

	function formatTime(epochMs: number): string {
		return new Date(epochMs).toLocaleString(undefined, {
			month: 'short',
			day: 'numeric',
			hour: '2-digit',
			minute: '2-digit',
			second: '2-digit'
		});
	}

	function formatDuration(ms: number): string {
		if (ms < 1000) return `${ms}ms`;
		return `${(ms / 1000).toFixed(1)}s`;
	}

	function formatPercent(ratio: number): string {
		return `${(ratio * 100).toFixed(1)}%`;
	}

	function formatTokens(n: number | null | undefined): string {
		return (n ?? 0).toLocaleString();
	}

	function pressureColor(mode: PressureMode | null | undefined): string {
		switch (mode) {
			case 'NORMAL':
				return 'var(--color-feedback-success-fg)';
			case 'SOFT_COMPRESSION':
				return 'var(--color-feedback-warning-fg)';
			case 'HARD_COMPRESSION':
				return 'var(--color-feedback-error-fg)';
			case 'EMERGENCY':
				return 'var(--color-interactive-destructive)';
			default:
				return 'var(--color-text-secondary)';
		}
	}

	function classBarWidth(decision: ClassDecision, budget: number): string {
		if (budget <= 0) return '0%';
		const pct = Math.min((decision.actualTokens / budget) * 100, 100);
		return `${pct.toFixed(1)}%`;
	}

	function classColor(decision: ClassDecision): string {
		if (!decision.included) return 'var(--color-text-disabled)';
		if (decision.degraded) return 'var(--color-feedback-warning-fg)';
		return 'var(--color-feedback-success-fg)';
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
						{@render recordsTable(recs, true)}
					</div>
				</div>
			{/each}
		{:else if records.length > 0}
			<div class="records-table-wrapper">
				{@render recordsTable(records, false)}
			</div>
		{:else}
			<p class="empty-text">No telemetry records available.</p>
		{/if}
	{/if}
</div>

{#snippet recordsTable(items: TelemetryRecord[], hideModel: boolean)}
	<table class="records-table">
		<thead>
			<tr>
				<th class="col-expand"></th>
				<th>Time</th>
				{#if !hideModel}
					<th>Model</th>
				{/if}
				<th class="col-num">Prompt</th>
				<th class="col-num">Budget</th>
				<th class="col-num">Utilization</th>
				<th>Pressure</th>
				<th class="col-num">Duration</th>
			</tr>
		</thead>
		<tbody>
			{#each items as record, recIdx (record.correlationId ?? `_idx_${recIdx}`)}
				{@const isExpanded = expandedRows.has(record.correlationId)}
				<tr
					class="record-row"
					class:expanded={isExpanded}
					onclick={() => toggleRow(record.correlationId)}
				>
					<td class="cell-expand">
						<svg
							width="12"
							height="12"
							viewBox="0 0 24 24"
							fill="none"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
							stroke-linejoin="round"
							class="expand-icon"
							class:rotated={isExpanded}
							aria-hidden="true"
						>
							<polyline points="9 18 15 12 9 6" />
						</svg>
					</td>
					<td class="cell-time"
						>{formatTime(record.timestampEpochMillis)}
						<br />{record.registrationId
							? (names.get(record.registrationId) ?? 'Unavailable registration')
							: 'Registration unknown'}</td
					>
					{#if !hideModel}
						<td class="cell-model">{record.normalizedModelId}</td>
					{/if}
					<td class="cell-num">{formatTokens(record.totalPromptTokens)}</td>
					<td class="cell-num">{formatTokens(record.totalAvailableBudget)}</td>
					<td class="cell-num">{formatPercent(record.utilizationRatio)}</td>
					<td>
						<span class="pressure-badge" style="color: {pressureColor(record.pressureMode)}">
							{PRESSURE_LABELS[record.pressureMode]}
						</span>
					</td>
					<td class="cell-num">{formatDuration(record.assemblyDurationMillis)}</td>
				</tr>
				{#if isExpanded}
					<tr class="detail-row">
						<td colspan={hideModel ? 7 : 8}>
							<div class="detail-panel">
								<div class="detail-meta">
									<span class="detail-item"
										>Reserved output: {formatTokens(record.reservedOutputTokens)}</span
									>
									<span class="detail-item"
										>Registration: <code>{record.registrationId ?? 'Unknown'}</code></span
									><span class="detail-item"
										>Conversation: <code>{record.conversationId}</code></span
									>
								</div>

								{#if (record.classDecisions ?? []).length > 0}
									<table class="decisions-table">
										<thead>
											<tr>
												<th>Content class</th>
												<th class="col-num">Allocated</th>
												<th class="col-num">Actual</th>
												<th class="col-num">Items</th>
												<th>Status</th>
												<th class="col-bar">Distribution</th>
											</tr>
										</thead>
										<tbody>
											{#each record.classDecisions ?? [] as decision, decIdx (`${decision.contentClass}-${decIdx}`)}
												<tr class:excluded={!decision.included}>
													<td class="cell-class">
														{CLASS_LABELS[decision.contentClass] ?? decision.contentClass}
													</td>
													<td class="cell-num">{formatTokens(decision.allocatedTokens)}</td>
													<td class="cell-num">{formatTokens(decision.actualTokens)}</td>
													<td class="cell-num">{decision.itemCount}</td>
													<td>
														{#if !decision.included}
															<span class="status-chip excluded">Excluded</span>
														{:else if decision.degraded}
															<span
																class="status-chip degraded"
																title={decision.degradationReason ?? ''}
																>{decision.degradationReason
																	? decision.degradationReason
																	: 'Degraded'}</span
															>
														{:else}
															<span class="status-chip included">Included</span>
														{/if}
													</td>
													<td class="cell-bar">
														<div class="bar-track">
															<div
																class="bar-fill"
																style="width: {classBarWidth(
																	decision,
																	record.totalAvailableBudget
																)}; background: {classColor(decision)}"
															></div>
														</div>
													</td>
												</tr>
											{/each}
										</tbody>
									</table>
								{:else}
									<p class="empty-decisions">No class decisions recorded.</p>
								{/if}
							</div>
						</td>
					</tr>
				{/if}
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

	.col-expand {
		width: 28px;
	}

	.col-num {
		text-align: right;
	}

	.record-row {
		cursor: pointer;
		transition: background-color var(--duration-fast) var(--ease-out);
	}

	.record-row:hover {
		background: var(--color-state-hover-bg);
	}

	.record-row.expanded {
		background: var(--color-surface-sunken);
	}

	.cell-expand {
		text-align: center;
		color: var(--color-text-tertiary);
	}

	.expand-icon {
		transition: transform var(--duration-fast) var(--ease-out);
	}

	.expand-icon.rotated {
		transform: rotate(90deg);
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
	}

	.detail-row td {
		padding: 0 !important;
		border-bottom: 1px solid var(--color-border-subtle);
	}

	.detail-panel {
		padding: var(--space-3) var(--space-4);
		background: var(--color-surface-sunken);
		display: flex;
		flex-direction: column;
		gap: var(--space-3);
	}

	.detail-meta {
		display: flex;
		flex-wrap: wrap;
		gap: var(--space-2) var(--space-4);
	}

	.detail-item {
		font-size: var(--font-size-xs);
		color: var(--color-text-tertiary);
	}

	.detail-item code {
		font-family: var(--font-mono);
		font-size: var(--font-size-xs);
		color: var(--color-text-secondary);
		background: var(--color-surface-elevated);
		padding: var(--space-0_5) var(--space-1);
		border-radius: var(--radius-sm);
	}

	.decisions-table {
		width: 100%;
		border-collapse: collapse;
		font-size: var(--font-size-xs);
	}

	.decisions-table th {
		text-align: left;
		font-weight: var(--font-weight-medium);
		color: var(--color-text-tertiary);
		padding: var(--space-1) var(--space-2);
		border-bottom: 1px solid var(--color-border-subtle);
		white-space: nowrap;
	}

	.decisions-table td {
		padding: var(--space-1) var(--space-2);
		color: var(--color-text-primary);
	}

	.decisions-table tr.excluded {
		opacity: 0.5;
	}

	.cell-class {
		white-space: nowrap;
	}

	.col-bar {
		width: 120px;
	}

	.cell-bar {
		width: 120px;
	}

	.bar-track {
		height: 6px;
		background: var(--color-border-subtle);
		border-radius: 3px;
		overflow: hidden;
	}

	.bar-fill {
		height: 100%;
		border-radius: 3px;
		transition: width var(--duration-normal) var(--ease-out);
	}

	.status-chip {
		display: inline-block;
		font-size: var(--font-size-xs);
		font-weight: var(--font-weight-medium);
		padding: 0 var(--space-1_5);
		border-radius: var(--radius-sm);
		white-space: nowrap;
		max-width: 160px;
		overflow: hidden;
		text-overflow: ellipsis;
	}

	.status-chip.included {
		color: var(--color-feedback-success-fg);
	}

	.status-chip.degraded {
		color: var(--color-feedback-warning-fg);
	}

	.status-chip.excluded {
		color: var(--color-text-disabled);
	}

	.empty-text,
	.empty-decisions {
		font-size: var(--font-size-sm);
		color: var(--color-text-tertiary);
		text-align: center;
		padding: var(--space-6) 0;
		margin: 0;
	}

	.empty-decisions {
		font-size: var(--font-size-xs);
		padding: var(--space-3) 0;
	}

	@media (prefers-reduced-motion: reduce) {
		.record-row,
		.expand-icon,
		.bar-fill {
			transition: none;
		}
	}
</style>
