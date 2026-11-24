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

import { SvelteMap, SvelteSet } from 'svelte/reactivity';
import { authService } from '#lib/auth/service.svelte.ts';
import { folderApi } from './api.ts';
import { type Folder, type FolderTreeNode, parseFolderResponse, buildFolderTree } from './types.ts';

let folders: Folder[] = $state([]);
let isLoading: boolean = $state(false);

function getTree(): FolderTreeNode[] {
	return buildFolderTree(folders);
}

function getThreadFolderIndex(): Map<string, string> {
	const index = new SvelteMap<string, string>();
	for (const folder of folders) {
		for (const item of folder.items) {
			if (item.type === 'conversation') {
				index.set(item.id, folder.id);
			}
		}
	}
	return index;
}

async function loadFolders(): Promise<void> {
	if (isLoading) return;
	const guard = authService.createSessionGuard();
	isLoading = true;
	try {
		const raw = await folderApi.list();
		if (!guard.isValid()) return;
		folders = raw.map(parseFolderResponse);
	} catch {
		// Silently degrade — folders are optional UI enhancement
	} finally {
		if (guard.isValid()) {
			isLoading = false;
		}
	}
}

async function createFolder(name: string, parentFolderId?: string | null): Promise<Folder | null> {
	const guard = authService.createSessionGuard();
	try {
		const raw = await folderApi.create({ name, parentFolderId });
		if (!guard.isValid()) return null;
		const folder = parseFolderResponse(raw);
		folders = [...folders, folder];
		return folder;
	} catch {
		return null;
	}
}

async function renameFolder(id: string, name: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	try {
		const raw = await folderApi.update(id, { name });
		if (!guard.isValid()) return false;
		const updated = parseFolderResponse(raw);
		folders = folders.map((f) => (f.id === id ? updated : f));
		return true;
	} catch {
		return false;
	}
}

async function deleteFolder(id: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	try {
		await folderApi.remove(id);
		if (!guard.isValid()) return false;
		// Remove folder and all descendants from local state
		const idsToRemove = new SvelteSet<string>();
		idsToRemove.add(id);
		let changed = true;
		while (changed) {
			changed = false;
			for (const f of folders) {
				if (f.parentFolderId && idsToRemove.has(f.parentFolderId) && !idsToRemove.has(f.id)) {
					idsToRemove.add(f.id);
					changed = true;
				}
			}
		}
		folders = folders.filter((f) => !idsToRemove.has(f.id));
		return true;
	} catch {
		return false;
	}
}

async function toggleExpanded(id: string): Promise<void> {
	const folder = folders.find((f) => f.id === id);
	if (!folder) return;

	// Optimistic update
	const newExpanded = !folder.expanded;
	folders = folders.map((f) => (f.id === id ? { ...f, expanded: newExpanded } : f));

	try {
		await folderApi.update(id, { expanded: newExpanded });
	} catch {
		// Revert on failure
		folders = folders.map((f) => (f.id === id ? { ...f, expanded: !newExpanded } : f));
	}
}

async function moveThreadToFolder(threadId: string, folderId: string): Promise<boolean> {
	const guard = authService.createSessionGuard();

	// Remove from old folder first (if any)
	const currentFolderId = getThreadFolderIndex().get(threadId);
	if (currentFolderId) {
		if (currentFolderId === folderId) return true;
		try {
			await folderApi.removeItem(currentFolderId, 'conversation', threadId);
			if (!guard.isValid()) return false;
			folders = folders.map((f) => {
				if (f.id === currentFolderId) {
					return {
						...f,
						items: f.items.filter((i) => !(i.type === 'conversation' && i.id === threadId))
					};
				}
				return f;
			});
		} catch {
			return false;
		}
	}

	// Add to new folder
	try {
		const raw = await folderApi.addItem(folderId, { type: 'conversation', id: threadId });
		if (!guard.isValid()) return false;
		const updated = parseFolderResponse(raw);
		folders = folders.map((f) => (f.id === folderId ? updated : f));
		return true;
	} catch {
		return false;
	}
}

async function removeThreadFromFolder(threadId: string, folderId: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	try {
		await folderApi.removeItem(folderId, 'conversation', threadId);
		if (!guard.isValid()) return false;
		folders = folders.map((f) => {
			if (f.id === folderId) {
				return {
					...f,
					items: f.items.filter((i) => !(i.type === 'conversation' && i.id === threadId))
				};
			}
			return f;
		});
		return true;
	} catch {
		return false;
	}
}

function clearOnLogout() {
	folders = [];
	isLoading = false;
}

export const folderStore = {
	get folders() {
		return folders;
	},
	get isLoading() {
		return isLoading;
	},
	get tree() {
		return getTree();
	},
	get threadFolderIndex() {
		return getThreadFolderIndex();
	},
	loadFolders,
	createFolder,
	renameFolder,
	deleteFolder,
	toggleExpanded,
	moveThreadToFolder,
	removeThreadFromFolder,
	clearOnLogout
};
