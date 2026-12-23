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
import { api } from '#lib/api/client.ts';

export async function readModelPages<T>(
	projection: 'includeDeleted' | 'requireRoute',
	current: () => boolean,
	onSetup?: (hint: string) => void
): Promise<T[]> {
	const rows: T[] = [];
	const seen = new Set<string>();
	let path = '/api/models?' + projection + '=true';
	while (current()) {
		const page = await api.getWithHeaders<T[]>(path);
		if (!current()) break;
		const setup = page.headers.get('X-Model-Setup');
		if (setup) onSetup?.(setup);
		rows.push(...page.data);
		if (page.headers.get('X-Has-More') !== 'true') break;
		const cursor = page.headers.get('X-Next-Cursor');
		if (!cursor || seen.has(cursor)) throw new Error('Invalid model page cursor');
		seen.add(cursor);
		path = '/api/models?' + projection + '=true&after=' + encodeURIComponent(cursor);
	}
	return rows;
}
