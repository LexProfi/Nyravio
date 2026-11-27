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
import { toast } from 'svelte-sonner';
import { authService } from '#lib/auth/service.svelte.ts';
import { folderApi } from './api.ts';
import { type Folder, type FolderTreeNode, parseFolderResponse, buildFolderTree } from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';
import { beginOperation, type OperationContext } from '#lib/api/operation.ts';

let folders: Folder[] = $state([]);
let isLoading: boolean = $state(false);
// Plain counter (not $state) — staleness guard for in-flight operations.
// Incremented on every mutation; loads check it before applying responses.
let generation = 0;
let activeLoad: OperationContext | null = null;

function getTree(): FolderTreeNode[] {
	return buildFolderTree(folders);
}

const threadFolderIndex: Map<string, string> = $derived.by(() => {
	const index = new SvelteMap<string, string>();
	for (const folder of folders) {
		for (const item of folder.items) {
			if (item.type === 'conversation') {
				index.set(item.id, folder.id);
			}
		}
	}
	return index;
});

async function loadFolders(): Promise<void> {
	if (activeLoad) return;
	const op = beginOperation(authService.createSessionGuard());
	activeLoad = op;
	const gen = generation;
	isLoading = true;
	try {
		const raw = await folderApi.list();
		if (activeLoad !== op || gen !== generation) return;
		folders = raw.map(parseFolderResponse);
	} catch {
		// Silently degrade — folders are optional UI enhancement
	} finally {
		if (activeLoad === op) {
			activeLoad = null;
			isLoading = false;
		}
	}
}

async function createFolder(name: string, parentFolderId?: string | null): Promise<Folder | null> {
	const guard = authService.createSessionGuard();
	generation++;
	const snapshot = folders;
	// Optimistic: add temporary folder
	const tempId = `_tmp_${Date.now()}`;
	const tempFolder: Folder = {
		id: tempId,
		name,
		parentFolderId: parentFolderId ?? null,
		expanded: true,
		position: folders.length,
		items: [],
		createdAt: new Date().toISOString(),
		updatedAt: new Date().toISOString()
	};
	folders = [...folders, tempFolder];
	try {
		const raw = await folderApi.create({ name, parentFolderId });
		if (!guard.isValid()) return null;
		const folder = parseFolderResponse(raw);
		// Replace temp folder with server response
		folders = folders.map((f) => (f.id === tempId ? folder : f));
		return folder;
	} catch {
		if (guard.isValid()) {
			folders = snapshot;
			toast.error('Failed to create folder');
		}
		return null;
	}
}

async function renameFolder(id: string, name: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	generation++;
	const snapshot = folders;
	// Optimistic: rename immediately
	folders = folders.map((f) => (f.id === id ? { ...f, name } : f));
	try {
		const raw = await folderApi.update(id, { name });
		if (!guard.isValid()) return false;
		const updated = parseFolderResponse(raw);
		folders = folders.map((f) => (f.id === id ? updated : f));
		return true;
	} catch {
		if (guard.isValid()) {
			folders = snapshot;
			toast.error('Failed to rename folder');
		}
		return false;
	}
}

async function deleteFolder(id: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	generation++;
	const snapshot = folders;
	// Optimistic: remove folder and all descendants immediately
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
	try {
		await folderApi.remove(id);
		if (!guard.isValid()) return false;
		return true;
	} catch {
		if (guard.isValid()) {
			folders = snapshot;
			toast.error('Failed to delete folder');
		}
		return false;
	}
}

async function toggleExpanded(id: string): Promise<void> {
	const folder = folders.find((f) => f.id === id);
	if (!folder) return;

	const guard = authService.createSessionGuard();
	const newExpanded = !folder.expanded;
	folders = folders.map((f) => (f.id === id ? { ...f, expanded: newExpanded } : f));

	try {
		await folderApi.update(id, { expanded: newExpanded });
	} catch {
		if (!guard.isValid()) return;
		folders = folders.map((f) => (f.id === id ? { ...f, expanded: !newExpanded } : f));
	}
}

async function moveThreadToFolder(threadId: string, folderId: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	generation++;

	const currentFolderId = threadFolderIndex.get(threadId);
	if (currentFolderId === folderId) return true;

	const snapshot = folders;
	// Optimistic: move thread to target folder immediately
	folders = folders.map((f) => {
		if (f.id === folderId) {
			const alreadyHas = f.items.some((i) => i.type === 'conversation' && i.id === threadId);
			if (alreadyHas) return f;
			return { ...f, items: [...f.items, { type: 'conversation' as const, id: threadId }] };
		}
		return {
			...f,
			items: f.items.filter((i) => !(i.type === 'conversation' && i.id === threadId))
		};
	});

	try {
		const raw = await folderApi.addItem(folderId, { type: 'conversation', id: threadId });
		if (!guard.isValid()) return false;
		const updated = parseFolderResponse(raw);
		// Reconcile with authoritative server response
		folders = folders.map((f) => {
			if (f.id === folderId) return updated;
			return {
				...f,
				items: f.items.filter((i) => !(i.type === 'conversation' && i.id === threadId))
			};
		});
		return true;
	} catch {
		if (guard.isValid()) {
			folders = snapshot;
			toast.error('Failed to move conversation');
		}
		return false;
	}
}

async function removeThreadFromFolder(threadId: string, folderId: string): Promise<boolean> {
	const guard = authService.createSessionGuard();
	generation++;
	const snapshot = folders;
	// Optimistic: remove thread immediately
	folders = folders.map((f) => {
		if (f.id === folderId) {
			return {
				...f,
				items: f.items.filter((i) => !(i.type === 'conversation' && i.id === threadId))
			};
		}
		return f;
	});
	try {
		await folderApi.removeItem(folderId, 'conversation', threadId);
		if (!guard.isValid()) return false;
		return true;
	} catch {
		if (guard.isValid()) {
			folders = snapshot;
			toast.error('Failed to remove conversation from folder');
		}
		return false;
	}
}

function clearOnLogout() {
	if (activeLoad) {
		activeLoad.abort();
		activeLoad = null;
	}
	folders = [];
	isLoading = false;
	generation++;
}

registerSessionStore(clearOnLogout);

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
		return threadFolderIndex;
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
