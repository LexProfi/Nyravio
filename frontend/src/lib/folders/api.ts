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
import { generateOperationId } from '#lib/api/operation.ts';
import type {
	FolderResponse,
	CreateFolderRequest,
	UpdateFolderRequest,
	FolderItemRequest
} from './types.ts';

const BASE = '/api/folders';

export const folderApi = {
	list(): Promise<FolderResponse[]> {
		return api.get<FolderResponse[]>(BASE);
	},

	create(req: CreateFolderRequest): Promise<FolderResponse> {
		return api.post<FolderResponse>(BASE, req, false, undefined, generateOperationId());
	},

	update(id: string, req: UpdateFolderRequest): Promise<FolderResponse> {
		return api.patch<FolderResponse>(
			`${BASE}/${encodeURIComponent(id)}`,
			req,
			generateOperationId()
		);
	},

	remove(id: string): Promise<void> {
		return api.delete(`${BASE}/${encodeURIComponent(id)}`, generateOperationId());
	},

	addItem(folderId: string, req: FolderItemRequest): Promise<FolderResponse> {
		return api.post<FolderResponse>(
			`${BASE}/${encodeURIComponent(folderId)}/items`,
			req,
			false,
			undefined,
			generateOperationId()
		);
	},

	removeItem(folderId: string, itemType: string, itemId: string): Promise<void> {
		return api.delete(
			`${BASE}/${encodeURIComponent(folderId)}/items/${encodeURIComponent(itemType)}/${encodeURIComponent(itemId)}`,
			generateOperationId()
		);
	}
};
