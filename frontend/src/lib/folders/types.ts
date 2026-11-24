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

export interface FolderItem {
	type: string;
	id: string;
}

/** Wire format from the backend — items is a JSON string. */
export interface FolderResponse {
	id: string;
	name: string;
	parentFolderId: string | null;
	position: number;
	expanded: boolean;
	items: string | null;
	data: string | null;
	meta: string | null;
	createdAt: string;
	updatedAt: string;
}

/** Parsed folder for UI consumption. */
export interface Folder {
	id: string;
	name: string;
	parentFolderId: string | null;
	position: number;
	expanded: boolean;
	items: FolderItem[];
	createdAt: string;
	updatedAt: string;
}

export interface FolderTreeNode {
	folder: Folder;
	children: FolderTreeNode[];
	depth: number;
}

export interface CreateFolderRequest {
	name: string;
	parentFolderId?: string | null;
	position?: number;
}

export interface UpdateFolderRequest {
	name?: string;
	parentFolderId?: string | null;
	moveToRoot?: boolean;
	position?: number;
	expanded?: boolean;
	items?: string;
	data?: string | null;
	meta?: string | null;
}

export interface FolderItemRequest {
	type: string;
	id: string;
}

export function parseFolderResponse(raw: FolderResponse): Folder {
	let items: FolderItem[] = [];
	if (raw.items) {
		try {
			items = JSON.parse(raw.items) as FolderItem[];
		} catch {
			items = [];
		}
	}
	return {
		id: raw.id,
		name: raw.name,
		parentFolderId: raw.parentFolderId,
		position: raw.position,
		expanded: raw.expanded,
		items,
		createdAt: raw.createdAt,
		updatedAt: raw.updatedAt
	};
}

export function buildFolderTree(folders: Folder[]): FolderTreeNode[] {
	const byId = new Map<string, FolderTreeNode>();
	for (const folder of folders) {
		byId.set(folder.id, { folder, children: [], depth: 0 });
	}

	const roots: FolderTreeNode[] = [];
	for (const node of byId.values()) {
		const parentId = node.folder.parentFolderId;
		if (parentId && byId.has(parentId)) {
			byId.get(parentId)!.children.push(node);
		} else {
			roots.push(node);
		}
	}

	function assignDepth(nodes: FolderTreeNode[], depth: number) {
		for (const n of nodes) {
			n.depth = depth;
			n.children.sort((a, b) => a.folder.position - b.folder.position);
			assignDepth(n.children, depth + 1);
		}
	}

	roots.sort((a, b) => a.folder.position - b.folder.position);
	assignDepth(roots, 0);
	return roots;
}
