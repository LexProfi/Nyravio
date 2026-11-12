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
import type { FeedbackInfo, FeedbackRating } from '#lib/chat/types.ts';

export async function submitFeedback(
	threadId: string,
	messageId: string,
	rating: FeedbackRating,
	comment?: string
): Promise<FeedbackInfo> {
	return api.post<FeedbackInfo>(
		`/api/threads/${encodeURIComponent(threadId)}/messages/${encodeURIComponent(messageId)}/feedback`,
		{
			rating,
			comment
		}
	);
}
