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
	import type { ConnectionTestResult } from '#lib/admin/types.ts';
	let { result }: { result: ConnectionTestResult } = $props();
	const states = {
		VERIFIED: 'Verified',
		FAILED: 'Failed',
		UNKNOWN: 'Unknown',
		NOT_APPLICABLE: 'Not applicable'
	};
	const hints: Record<string, string> = {
		OK: 'Metadata verified. Generation was not tested.',
		DISABLED: 'Enable this connection before testing.',
		AUTH_UNKNOWN:
			'Metadata is accessible. This endpoint does not prove the credential was accepted.',
		CREDENTIAL_UNAVAILABLE:
			'Credential unavailable. Check the key or ask your operator to verify its binding.',
		UNAUTHORIZED: 'Authentication rejected. Check the credential and sign-in method.',
		FORBIDDEN: 'Metadata access denied. Check permissions. Generation access may differ.',
		UNSUPPORTED:
			'Metadata lookup unavailable. Check the base URL or ask whether discovery is supported.',
		INVALID_RESPONSE: 'Unexpected metadata format. Check the protocol and API base URL.',
		MODEL_UNAVAILABLE: 'Model unavailable. Check the identifier and access permissions.',
		MODEL_RESTRICTED: 'Check the model identifier and allowed models for this connection.',
		SERVICE: 'Provider unavailable. Try again later.',
		RATE_LIMITED: 'Provider rate limit reached. Wait before checking again.',
		TIMEOUT: 'Check timed out. Verify connectivity and try again.',
		TOO_LARGE: 'Metadata exceeds the check limit. Check a specific model instead.',
		NETWORK: 'No usable response. Check network access and the endpoint.',
		CHANGED: 'Configuration changed. Reload and test again.',
		CONFIGURATION: 'Check the endpoint and authentication settings.'
	};
	const checks = $derived([
		['Network', result.reachability],
		['Protocol', result.protocol],
		['Authentication', result.authentication],
		[result.operation === 'GET_MODEL' ? 'Model lookup' : 'List models', result.permission],
		['Model availability', result.model],
		['Generation', result.generation]
	] as const);
</script>

<div class="evidence" role="status">
	<strong class:verified={result.success && result.reason === 'OK'}
		>{result.reason && Object.hasOwn(hints, result.reason)
			? hints[result.reason]
			: 'Check inconclusive. Review the connection and test again.'}</strong
	>
	<details>
		<summary
			>Check details{#if result.statusCode}
				· HTTP {result.statusCode}{/if} · {result.responseTimeMs} ms</summary
		>
		<dl>
			{#each checks as [label, state] (label)}<dt>{label}</dt>
				<dd>{states[state ?? 'UNKNOWN']}</dd>{/each}
		</dl>
	</details>
</div>

<style>
	.evidence {
		min-width: 0;
		flex: 1;
		overflow-wrap: anywhere;
		font-size: var(--font-size-sm);
		line-height: 1.5;
	}
	strong {
		font-weight: var(--font-weight-medium);
	}
	.verified {
		color: var(--color-feedback-success-fg);
	}
	summary {
		cursor: pointer;
		margin-top: var(--space-1);
		color: var(--color-text-secondary);
	}
	dl {
		display: grid;
		grid-template-columns: 1fr auto;
		gap: var(--space-1) var(--space-2);
		margin: var(--space-2) 0 0;
	}
	dd {
		margin: 0;
		text-align: right;
	}
</style>
