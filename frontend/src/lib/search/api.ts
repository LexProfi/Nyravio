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
import type { SearchResponse, ThreadMessageMatch } from './types.ts';

export function searchConversations(params: {
	q: string;
	offset?: number;
	limit?: number;
	projectId?: string | null;
}): Promise<SearchResponse> {
	const qs = new URLSearchParams();
	qs.set('q', params.q);
	if (params.offset != null && params.offset > 0) qs.set('offset', String(params.offset));
	if (params.limit != null && params.limit > 0) qs.set('limit', String(params.limit));
	if (params.projectId) qs.set('projectId', params.projectId);
	return api.get<SearchResponse>(`/api/search/conversations?${qs.toString()}`);
}

export function searchThreadMessages(
	threadId: string,
	params: { q: string; limit?: number }
): Promise<ThreadMessageMatch[]> {
	const qs = new URLSearchParams();
	qs.set('q', params.q);
	if (params.limit != null && params.limit > 0) qs.set('limit', String(params.limit));
	return api.get<ThreadMessageMatch[]>(
		`/api/search/conversations/${encodeURIComponent(threadId)}/messages?${qs.toString()}`
	);
}
