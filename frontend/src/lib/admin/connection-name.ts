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

import type { ProviderConnectionResponse as Connection } from './types.ts';
export function hostLabel(url: string) {
	try {
		return new URL(url).host;
	} catch {
		return '';
	}
}
export function suggested(type: string, url: string) {
	const host = hostLabel(url);
	const kind =
		(
			{
				LOCAL: 'Local',
				OPENAI_COMPATIBLE: 'OpenAI compatible',
				GOOGLE: 'Google',
				ANTHROPIC: 'Anthropic'
			} as Record<string, string>
		)[type] ?? type;
	return host ? kind + ' · ' + host : kind;
}
export function connectionLabel(p: Connection, all: Connection[]) {
	const describe = (c: Connection) =>
		c.connectionName?.trim()
			? c.connectionName.trim() + ' · ' + hostLabel(c.baseUrl)
			: suggested(c.providerType, c.baseUrl);
	const label = describe(p);
	return all.some((x) => x.connectionIndex !== p.connectionIndex && describe(x) === label)
		? label + ' #' + p.connectionIndex
		: label;
}
export function bindingLabel(id: string | null | undefined, all: Connection[]) {
	const p = all.find((row) => String(row.connectionIndex) === id);
	return p
		? connectionLabel(p, all) + (p.enabled ? '' : ' · Disabled')
		: id
			? 'Connection unavailable'
			: 'Automatic routing';
}
