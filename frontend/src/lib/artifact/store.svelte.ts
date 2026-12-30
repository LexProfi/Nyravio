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

import { SvelteMap } from 'svelte/reactivity';
import {
	fetchThreadArtifacts,
	fetchArtifact,
	fetchArtifactVersions,
	fetchArtifactVersion,
	createArtifactVersion
} from './api.ts';

import { authService } from '#lib/auth/service.svelte.ts';
import type {
	ArtifactSummary,
	ArtifactFull,
	ArtifactFile,
	ArtifactType,
	StreamingArtifact,
	ArtifactStreamEvent,
	ArtifactVersionSummary,
	ArtifactVersionCreateResponse,
	CanvasMode
} from './types.ts';
import type { DiffViewStyle } from './diff.ts';

// Re-export types for consumers
export type {
	ArtifactSummary,
	ArtifactFull,
	ArtifactFile,
	StreamingArtifact,
	ArtifactStreamEvent,
	ArtifactVersionSummary,
	ArtifactVersionCreateResponse,
	CanvasMode,
	DiffViewStyle
};

function loadRatio(): number {
	try {
		const stored = localStorage.getItem('nyravio-canvas-ratio');
		if (stored) {
			const val = parseFloat(stored);
			if (!Number.isNaN(val) && val >= 0.2 && val <= 0.8) return val;
		}
	} catch {
		// SSR or storage error
	}
	return 0.4;
}

let canvasWidthRatio: number = $state(loadRatio());

// One instance per conversation. Provider identifiers are only unique within a thread.
export function createArtifactStore() {
	let loadRevision = 0;
	let generation = 0;
	let dismissed = false;
	// A stopped visual draft is never a persisted version or a preview candidate.
	let interrupted = $state.raw<StreamingArtifact | null>(null);
	const artifacts: SvelteMap<string, ArtifactSummary[]> = new SvelteMap();
	const streamingArtifacts: SvelteMap<string, StreamingArtifact> = new SvelteMap();
	const artifactContents: SvelteMap<string, string> = new SvelteMap();
	const artifactFiles: SvelteMap<string, ArtifactFile[]> = new SvelteMap();
	const versionLists: SvelteMap<string, ArtifactVersionSummary[]> = new SvelteMap();
	const versionContents: SvelteMap<string, ArtifactFull> = new SvelteMap();
	let activeArtifactId: string | null = $state(null);
	let selectedVersion: number | null = $state(null);
	let versionLoadFailed = $state(false);
	let versionPanelOpen: boolean = $state(false);
	let canvasMode: CanvasMode = $state('hidden');
	let diffMode: DiffViewStyle | null = $state(null);
	let diffBaseVersion: number | null = $state(null);
	let diffCompareVersion: number | null = $state(null);
	let editingArtifactId: string | null = $state(null);
	let editedContent: string | null = $state(null);
	let editOriginalContent: string | null = $state(null);

	async function loadArtifacts(threadId: string): Promise<void> {
		const epoch = generation;
		const guard = authService.createSessionGuard();
		try {
			const revision = ++loadRevision;
			const result = await fetchThreadArtifacts(threadId);
			if (revision !== loadRevision) return;
			if (epoch !== generation || !guard.isValid()) return;
			const previous = artifacts.get(threadId);
			for (const item of result) {
				const cached = previous?.find((entry) => entry.artifactId === item.artifactId);
				if (cached && item.version !== cached.version) {
					artifactContents.delete(item.artifactId);
					artifactFiles.delete(item.artifactId);
					if (activeArtifactId === item.artifactId) {
						clearSelectedVersion();
						stopDiff();
					}
					versionLists.delete(item.artifactId);
				}
			}
			if (
				activeArtifactId &&
				!streamingArtifacts.has(activeArtifactId) &&
				!result.some((a) => a.artifactId === activeArtifactId) &&
				editingArtifactId === null
			)
				closeCanvas();
			artifacts.set(threadId, result);
		} catch {
			// supplementary data, silently fail
		}
	}

	function handleArtifactEvent(threadId: string, event: ArtifactStreamEvent): void {
		const existing = streamingArtifacts.get(event.id);
		if (existing?.isComplete) return;
		const type = event.type?.trim() as ArtifactType | undefined;
		streamingArtifacts.set(event.id, {
			artifactId: event.id,
			threadId,
			type: type || existing?.type || null,
			language: event.language ?? existing?.language ?? null,
			title: event.title ?? existing?.title ?? null,
			content: (existing?.content ?? '') + (event.contentDelta ?? ''),
			isComplete: event.version != null
		});
		if (existing || dismissed || editingArtifactId) return;
		interrupted = null;
		if (canvasMode === 'hidden') canvasMode = 'docked';
		selectedVersion = null;
		versionPanelOpen = false;
		stopDiff();
		activeArtifactId = event.id;
	}

	function finalizeStreamingArtifacts(
		threadId: string,
		branchChanged = false
	): Promise<void> | undefined {
		// Only the server knows the next visible version across sibling branches.
		if (streamingArtifacts.size || (branchChanged && artifacts.get(threadId)?.length)) {
			const before = artifacts.get(threadId)?.find((item) => item.artifactId === activeArtifactId);
			return loadArtifacts(threadId).finally(() => {
				const saved = artifacts.get(threadId)?.find((item) => item.artifactId === activeArtifactId);
				discardStreamingArtifacts(
					threadId,
					!saved || (before?.artifactId === saved.artifactId && saved.version === before.version)
				);
			});
		}
		dismissed = false;
	}

	function discardStreamingArtifacts(threadId: string, stopped = false): void {
		const current = activeArtifactId && streamingArtifacts.get(activeArtifactId);
		if (
			current &&
			current.threadId === threadId &&
			!dismissed &&
			!editingArtifactId &&
			(stopped || !current.isComplete) &&
			(!current.type || !['code', 'formatted_document', 'rich_document'].includes(current.type))
		) {
			interrupted = current;
		}
		dismissed = false;
		const toDelete: string[] = [];
		for (const [id, art] of streamingArtifacts) {
			if (art.threadId === threadId) {
				toDelete.push(id);
			}
		}
		for (const id of toDelete) {
			streamingArtifacts.delete(id);
		}
		if (activeArtifactId && toDelete.includes(activeArtifactId)) {
			const saved = artifacts.get(threadId) ?? [];
			if (!saved.some((item) => item.artifactId === activeArtifactId)) {
				activeArtifactId = saved.at(-1)?.artifactId ?? null;
				if (!activeArtifactId && !interrupted) canvasMode = 'hidden';
			}
		}
	}

	function setActiveArtifact(artifactId: string): void {
		interrupted = null;
		activeArtifactId = artifactId;
		selectedVersion = null;
		versionPanelOpen = false;
		stopDiff();
		stopEditing();
		if (canvasMode === 'hidden' || canvasMode === 'minimized') {
			canvasMode = 'docked';
		}
	}

	function openCanvas(): void {
		canvasMode = 'docked';
	}

	function closeCanvas(): void {
		interrupted = null;
		dismissed = streamingArtifacts.size > 0;
		canvasMode = 'hidden';
		activeArtifactId = null;
		selectedVersion = null;
		versionPanelOpen = false;
		stopDiff();
		stopEditing();
	}

	function maximizeCanvas(): void {
		canvasMode = 'maximized';
	}

	function minimizeCanvas(): void {
		canvasMode = 'minimized';
	}

	function toggleCanvas(): void {
		if (canvasMode === 'hidden') {
			canvasMode = 'docked';
		} else {
			canvasMode = 'hidden';
		}
	}

	function setCanvasWidthRatio(ratio: number): void {
		canvasWidthRatio = Math.max(0.2, Math.min(0.8, ratio));
		try {
			localStorage.setItem('nyravio-canvas-ratio', String(canvasWidthRatio));
		} catch {
			// SSR or storage error
		}
	}

	async function loadArtifactContent(artifactId: string): Promise<string | null> {
		const cached = artifactContents.get(artifactId);
		if (cached !== undefined) return cached;
		const epoch = generation;
		const guard = authService.createSessionGuard();
		try {
			const full = await fetchArtifact(artifactId);
			if (epoch !== generation || !guard.isValid()) return null;
			for (const list of artifacts.values()) {
				const item = list.find((a) => a.artifactId === artifactId);
				if (item && item.version !== full.version) return null;
			}
			artifactContents.set(artifactId, full.content ?? '');
			if (full.files && full.files.length > 0) {
				artifactFiles.set(artifactId, full.files);
			}
			return full.content ?? '';
		} catch {
			return null;
		}
	}

	function getActiveArtifactFiles(): ArtifactFile[] | null {
		if (!activeArtifactId) return null;
		return artifactFiles.get(activeArtifactId) ?? null;
	}

	function getArtifactsForMessage(threadId: string, messageId: string): ArtifactSummary[] {
		return (artifacts.get(threadId) ?? []).flatMap((item) => {
			if (item.messageId === messageId) return [item];
			const reference = item.earlierMessages?.find((ref) => ref.messageId === messageId);
			return reference ? [{ ...item, ...reference }] : [];
		});
	}

	function openMessageArtifact(threadId: string, messageId: string, id: string) {
		const item = artifacts.get(threadId)?.find((item) => item.artifactId === id);
		if (!item) return;
		if (
			saving ||
			(editedContent !== editOriginalContent && !window.confirm('Discard unsaved changes?'))
		)
			return;
		const reference = item.earlierMessages?.find((ref) => ref.messageId === messageId);
		setActiveArtifact(id);
		if (reference) void selectVersion(id, reference.version);
	}

	function getCurrentThreadArtifacts(
		threadId: string | null
	): (ArtifactSummary | StreamingArtifact)[] {
		if (!threadId) return [];
		const persisted = artifacts.get(threadId) ?? [];
		const streaming: StreamingArtifact[] = [];
		for (const [, art] of streamingArtifacts) {
			if (art.threadId === threadId && art.artifactId !== editingArtifactId) streaming.push(art);
		}
		return [
			...persisted.filter(
				(a) => a.artifactId === editingArtifactId || !streamingArtifacts.has(a.artifactId)
			),
			...streaming
		];
	}

	function getActiveArtifactContent(): string | null {
		if (!activeArtifactId) return null;
		// Check streaming artifacts first (still in progress)
		const streaming = streamingArtifacts.get(activeArtifactId);
		if (streaming && editingArtifactId !== activeArtifactId) return streaming.content;
		// Fall back to persisted content cache
		return artifactContents.get(activeArtifactId) ?? null;
	}

	async function loadVersions(artifactId: string): Promise<void> {
		const epoch = generation;
		const guard = authService.createSessionGuard();
		try {
			const result = await fetchArtifactVersions(artifactId);
			if (epoch !== generation || !guard.isValid()) return;
			versionLists.set(artifactId, result);
		} catch {
			// Supplementary data, silently fail
		}
	}

	const pendingVersions = new SvelteMap<string, Promise<void>>();
	let diffRevision = 0;
	let diffLoadFailed = $state(false);

	function ensureVersion(artifactId: string, version: number) {
		const key = `${artifactId}@${version}`;
		if (versionContents.has(key)) return;
		const pending = pendingVersions.get(key);
		if (pending) return pending;
		const epoch = generation;
		const guard = authService.createSessionGuard();
		const load = fetchArtifactVersion(artifactId, version)
			.then((full) => {
				if (epoch === generation && guard.isValid()) versionContents.set(key, full);
			})
			.finally(() => {
				if (pendingVersions.get(key) === load) pendingVersions.delete(key);
			});
		pendingVersions.set(key, load);
		return load;
	}

	async function selectVersion(artifactId: string, version: number): Promise<void> {
		const epoch = generation;
		const guard = authService.createSessionGuard();
		selectedVersion = version;
		versionLoadFailed = false;
		const key = `${artifactId}@${version}`;
		try {
			await ensureVersion(artifactId, version);
		} catch {
			if (
				epoch !== generation ||
				!guard.isValid() ||
				activeArtifactId !== artifactId ||
				selectedVersion !== version
			)
				return;
			versionLoadFailed = !versionContents.has(key);
		}
	}

	function clearSelectedVersion(): void {
		selectedVersion = null;
	}

	function toggleVersionPanel(): void {
		versionPanelOpen = !versionPanelOpen;
		if (versionPanelOpen && activeArtifactId) {
			loadVersions(activeArtifactId);
		}
		if (!versionPanelOpen) {
			selectedVersion = null;
		}
	}

	function getVersions(artifactId: string): ArtifactVersionSummary[] {
		return versionLists.get(artifactId) ?? [];
	}

	function getVersionContent(artifactId: string, version: number): string | null {
		const entry = getVersion(artifactId, version);
		return entry ? (entry.content ?? '') : null;
	}

	function getVersion(artifactId: string, version: number) {
		return versionContents.get(`${artifactId}@${version}`) ?? null;
	}

	async function startDiff(
		artifactId: string,
		baseVersion: number,
		compareVersion: number,
		style: DiffViewStyle = 'side-by-side'
	): Promise<void> {
		const epoch = generation;
		const guard = authService.createSessionGuard();
		diffBaseVersion = baseVersion;
		diffCompareVersion = compareVersion;
		diffMode = style;
		const revision = ++diffRevision;
		diffLoadFailed = false;
		try {
			await Promise.all([
				ensureVersion(artifactId, baseVersion),
				ensureVersion(artifactId, compareVersion)
			]);
		} catch {
			if (revision !== diffRevision || epoch !== generation || !guard.isValid()) return;
			stopDiff();
			diffLoadFailed = true;
		}
	}

	function stopDiff(): void {
		diffRevision++;
		diffLoadFailed = false;
		diffMode = null;
		diffBaseVersion = null;
		diffCompareVersion = null;
	}

	function setDiffViewStyle(style: DiffViewStyle): void {
		diffMode = style;
	}

	function toggleDiffView(artifactId: string, style?: DiffViewStyle): void {
		if (diffMode !== null) {
			stopDiff();
			return;
		}
		// Find current version from the artifact summary
		let currentVer = 1;
		for (const [, list] of artifacts) {
			const match = list.find((a) => a.artifactId === artifactId);
			if (match) {
				currentVer = match.version;
				break;
			}
		}
		if (currentVer > 1) {
			activeArtifactId = artifactId;
			startDiff(artifactId, currentVer - 1, currentVer, style);
		}
	}

	let editBaseVersion: number | undefined;
	let saving = $state(false);
	let editSession = 0;
	function startEditing(artifactId: string, content: string, version?: number): void {
		editSession++;
		versionPanelOpen = false;
		editBaseVersion = version;
		editingArtifactId = artifactId;
		editedContent = content;
		editOriginalContent = content;
		stopDiff();
	}

	function updateEditedContent(content: string): void {
		if (editingArtifactId === null) return;
		editedContent = content;
	}

	function cancelEditing(): void {
		editingArtifactId = null;
		editedContent = null;
		editOriginalContent = null;
	}

	async function saveEditedContent(artifactId: string, baseVersion: number): Promise<boolean> {
		if (editedContent === null || editingArtifactId !== artifactId || saving) return false;
		saving = true;
		const session = editSession;
		const epoch = generation;
		const guard = authService.createSessionGuard();
		const contentSnapshot = editedContent;
		try {
			const response: ArtifactVersionCreateResponse = await createArtifactVersion(
				artifactId,
				contentSnapshot,
				editBaseVersion ?? baseVersion
			);
			if (epoch !== generation || !guard.isValid()) return false;
			loadRevision++;
			versionLists.delete(artifactId);
			artifactContents.set(artifactId, contentSnapshot);
			// Update version in artifact summaries
			for (const [threadId, list] of artifacts) {
				const idx = list.findIndex((a) => a.artifactId === artifactId);
				if (idx >= 0) {
					const updated = { ...list[idx], version: response.version };
					const newList = [...list];
					newList[idx] = updated;
					artifacts.set(threadId, newList);
					break;
				}
			}
			if (session === editSession && editingArtifactId === artifactId) {
				editOriginalContent = contentSnapshot;
				editBaseVersion = response.version;
				if (editedContent === contentSnapshot) cancelEditing();
			}
			return true;
		} catch {
			return false;
		} finally {
			saving = false;
		}
	}

	function stopEditing(): void {
		editingArtifactId = null;
		editedContent = null;
		editOriginalContent = null;
	}

	function clearOnLogout(): void {
		interrupted = null;
		generation++;
		loadRevision++;
		dismissed = false;
		artifacts.clear();
		streamingArtifacts.clear();
		artifactContents.clear();
		artifactFiles.clear();
		versionLists.clear();
		versionContents.clear();
		pendingVersions.clear();
		activeArtifactId = null;
		selectedVersion = null;
		versionPanelOpen = false;
		canvasMode = 'hidden';
		stopDiff();
		stopEditing();
	}

	return {
		get interrupted() {
			return interrupted;
		},
		get activeArtifactId() {
			return activeArtifactId;
		},
		get canvasMode() {
			return canvasMode;
		},
		get canvasWidthRatio() {
			return canvasWidthRatio;
		},
		get versionLoadFailed() {
			return selectedVersion !== null && versionLoadFailed;
		},
		get selectedVersion() {
			return selectedVersion;
		},
		get versionPanelOpen() {
			return versionPanelOpen;
		},
		get diffLoadFailed() {
			return diffLoadFailed;
		},
		get diffMode() {
			return diffMode;
		},
		get diffBaseVersion() {
			return diffBaseVersion;
		},
		get diffCompareVersion() {
			return diffCompareVersion;
		},
		get editingArtifactId() {
			return editingArtifactId;
		},
		get editedContent() {
			return editedContent;
		},
		get saving() {
			return saving;
		},
		get isDirty() {
			return editedContent !== null && editedContent !== editOriginalContent;
		},
		get activeStreaming() {
			return !!activeArtifactId && streamingArtifacts.has(activeArtifactId);
		},
		get hasArtifacts() {
			if (streamingArtifacts.size > 0) return true;
			for (const [, list] of artifacts) {
				if (list.length > 0) return true;
			}
			return false;
		},
		loadArtifacts,
		handleArtifactEvent,
		discardStreamingArtifacts,
		finalizeStreamingArtifacts,
		setActiveArtifact,
		openCanvas,
		closeCanvas,
		maximizeCanvas,
		minimizeCanvas,
		toggleCanvas,
		setCanvasWidthRatio,
		loadArtifactContent,
		getActiveArtifactFiles,
		getArtifactsForMessage,
		openMessageArtifact,
		getCurrentThreadArtifacts,
		getActiveArtifactContent,
		loadVersions,
		selectVersion,
		clearSelectedVersion,
		toggleVersionPanel,
		getVersions,
		getVersionContent,
		getVersion,
		startDiff,
		stopDiff,
		setDiffViewStyle,
		toggleDiffView,
		startEditing,
		updateEditedContent,
		cancelEditing,
		saveEditedContent,
		clearOnLogout
	};
}
