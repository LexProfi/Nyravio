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
import type {
	ArtifactSummary,
	ArtifactFull,
	ArtifactVersionSummary,
	ArtifactVersionCreateResponse
} from './types.ts';

export async function fetchThreadArtifacts(threadId: string): Promise<ArtifactSummary[]> {
	return api.get<ArtifactSummary[]>(`/api/threads/${threadId}/artifacts`);
}

export async function fetchArtifact(artifactId: string): Promise<ArtifactFull> {
	return api.get<ArtifactFull>(`/api/artifacts/${artifactId}`);
}

export async function fetchArtifactVersions(artifactId: string): Promise<ArtifactVersionSummary[]> {
	return api.get<ArtifactVersionSummary[]>(`/api/artifacts/${artifactId}/versions`);
}

export async function fetchArtifactVersion(
	artifactId: string,
	version: number
): Promise<ArtifactFull> {
	return api.get<ArtifactFull>(`/api/artifacts/${artifactId}/versions/${version}`);
}

export async function createArtifactVersion(
	artifactId: string,
	content: string,
	baseVersion: number
): Promise<ArtifactVersionCreateResponse> {
	return api.post<ArtifactVersionCreateResponse>(`/api/artifacts/${artifactId}/versions`, {
		content,
		baseVersion
	});
}

export function openVisualization(thread: string, message: string, line: number, source: string) {
	return api.post<{ artifactId: string }>(
		`/api/threads/${encodeURIComponent(thread)}/messages/${encodeURIComponent(message)}/visualizations`,
		{ line, source }
	);
}
