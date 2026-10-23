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
import { fetchThreadArtifacts, fetchArtifact } from './api.ts';
import type {
	ArtifactSummary,
	ArtifactFull,
	ArtifactType,
	StreamingArtifact,
	ArtifactStreamEvent,
	CanvasMode
} from './types.ts';

// Re-export types for consumers
export type { ArtifactSummary, ArtifactFull, StreamingArtifact, ArtifactStreamEvent, CanvasMode };

// Module-level reactive state
const artifacts: SvelteMap<string, ArtifactSummary[]> = new SvelteMap();
const streamingArtifacts: SvelteMap<string, StreamingArtifact> = new SvelteMap();
const artifactContents: SvelteMap<string, string> = new SvelteMap();
let activeArtifactId: string | null = $state(null);
let canvasMode: CanvasMode = $state('hidden');
let canvasWidthRatio: number = $state(loadRatio());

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

async function loadArtifacts(threadId: string): Promise<void> {
	try {
		const result = await fetchThreadArtifacts(threadId);
		artifacts.set(threadId, result);
	} catch {
		// supplementary data, silently fail
	}
}

function handleArtifactEvent(threadId: string, event: ArtifactStreamEvent): void {
	const existing = streamingArtifacts.get(event.id);
	if (existing) {
		if (event.contentDelta) {
			streamingArtifacts.set(event.id, {
				...existing,
				content: existing.content + event.contentDelta,
				title: event.title ?? existing.title,
				isComplete: event.version !== undefined
			});
		} else if (event.version !== undefined) {
			// Completion signal
			streamingArtifacts.set(event.id, { ...existing, isComplete: true });
		}
	} else {
		// New streaming artifact
		const newArt: StreamingArtifact = {
			artifactId: event.id,
			type: (event.type || 'code') as ArtifactType,
			title: event.title ?? null,
			language: event.language ?? null,
			content: event.contentDelta ?? '',
			isComplete: false,
			threadId
		};
		streamingArtifacts.set(event.id, newArt);
		// Auto-open canvas if hidden
		if (canvasMode === 'hidden') {
			canvasMode = 'docked';
		}
		// Set as active
		activeArtifactId = event.id;
	}
}

function finalizeStreamingArtifacts(threadId: string): void {
	// Move streaming artifacts to persisted list
	const existing = artifacts.get(threadId) ?? [];
	const newSummaries: ArtifactSummary[] = [];
	for (const [, art] of streamingArtifacts) {
		if (art.threadId === threadId) {
			newSummaries.push({
				id: crypto.randomUUID(),
				artifactId: art.artifactId,
				threadId: art.threadId,
				messageId: null,
				type: art.type,
				title: art.title,
				language: art.language,
				version: 1,
				createdAt: new Date().toISOString()
			});
			artifactContents.set(art.artifactId, art.content);
		}
	}
	if (newSummaries.length > 0) {
		artifacts.set(threadId, [...existing, ...newSummaries]);
	}
	// Clear streaming artifacts for this thread
	const toDelete: string[] = [];
	for (const [id, art] of streamingArtifacts) {
		if (art.threadId === threadId) {
			toDelete.push(id);
		}
	}
	for (const id of toDelete) {
		streamingArtifacts.delete(id);
	}
}

function setActiveArtifact(artifactId: string): void {
	activeArtifactId = artifactId;
	if (canvasMode === 'hidden' || canvasMode === 'minimized') {
		canvasMode = 'docked';
	}
}

function openCanvas(): void {
	canvasMode = 'docked';
}

function closeCanvas(): void {
	canvasMode = 'hidden';
	activeArtifactId = null;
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
	try {
		const full = await fetchArtifact(artifactId);
		artifactContents.set(artifactId, full.content);
		return full.content;
	} catch {
		return null;
	}
}

function getArtifactsForMessage(messageId: string): ArtifactSummary[] {
	// Search across all thread artifacts for matching messageId
	for (const [, list] of artifacts) {
		const matching = list.filter((a) => a.messageId === messageId);
		if (matching.length > 0) return matching;
	}
	return [];
}

function getCurrentThreadArtifacts(threadId: string | null): (ArtifactSummary | StreamingArtifact)[] {
	if (!threadId) return [];
	const persisted = artifacts.get(threadId) ?? [];
	const streaming: StreamingArtifact[] = [];
	for (const [, art] of streamingArtifacts) {
		if (art.threadId === threadId) streaming.push(art);
	}
	return [...persisted, ...streaming];
}

function getActiveArtifactContent(): string | null {
	if (!activeArtifactId) return null;
	// Check streaming artifacts first (still in progress)
	const streaming = streamingArtifacts.get(activeArtifactId);
	if (streaming) return streaming.content;
	// Fall back to persisted content cache
	return artifactContents.get(activeArtifactId) ?? null;
}

function clearOnLogout(): void {
	artifacts.clear();
	streamingArtifacts.clear();
	artifactContents.clear();
	activeArtifactId = null;
	canvasMode = 'hidden';
}

export const artifactStore = {
	get activeArtifactId() {
		return activeArtifactId;
	},
	get canvasMode() {
		return canvasMode;
	},
	get canvasWidthRatio() {
		return canvasWidthRatio;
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
	finalizeStreamingArtifacts,
	setActiveArtifact,
	openCanvas,
	closeCanvas,
	maximizeCanvas,
	minimizeCanvas,
	toggleCanvas,
	setCanvasWidthRatio,
	loadArtifactContent,
	getArtifactsForMessage,
	getCurrentThreadArtifacts,
	getActiveArtifactContent,
	clearOnLogout
};
