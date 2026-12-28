/*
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
 */
import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { expect } from '@playwright/test';

export function sql(query: string) {
	return execFileSync(
		'docker',
		['exec', process.env.E2E_DB!, 'psql', '-U', 'e2e', '-At', '-v', 'ON_ERROR_STOP=1', '-c', query],
		{ encoding: 'utf8' }
	).trim();
}

export function marker() {
	return 'case' + randomBytes(8).toString('hex');
}

type Step = {
	text: string;
	first?: string;
	skill?: string;
	hold?: 'before' | 'stream';
	status?: 429 | 503;
	disconnect?: boolean;
};
export type Call = {
	hasLegacyMetadata: boolean;
	tools: string[];
	model: string;
	state: string;
	messages: { role: string; content: string }[];
};
// Keep browser cookies out of the provider control channel.
export function plan(...steps: Step[]) {
	return planAt(process.env.E2E_PROVIDER!, ...steps);
}

export async function planAt(provider: string, ...steps: Step[]) {
	const id = marker();
	const url = provider + '/cases/' + id;
	async function control(method: string, body?: string): Promise<Call[]> {
		const response = await fetch(url, { method, body, signal: AbortSignal.timeout(5000) });
		expect(response.status).toBe(200);
		return response.json();
	}
	await control('PUT', JSON.stringify(steps));
	return { id, calls: () => control('GET'), release: () => control('POST') };
}
