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

export type ArtifactType =
	| 'code'
	| 'document'
	| 'diagram'
	| 'vector_graphic'
	| 'data_table'
	| 'formatted_document'
	| 'interactive_component'
	| 'chart'
	| 'image'
	| 'spreadsheet'
	| 'rich_document';

export interface ArtifactSummary {
	earlierMessages?: Pick<
		ArtifactSummary,
		'artifactId' | 'messageId' | 'type' | 'title' | 'language' | 'version'
	>[];
	id: string;
	artifactId: string;
	threadId: string;
	messageId: string | null;
	type: ArtifactType;
	title: string | null;
	language: string | null;
	version: number;
	createdAt: string;
}

export interface ArtifactFile {
	path: string;
	contentType: string | null;
	content: string;
}

export interface ArtifactFull extends ArtifactSummary {
	content: string | null;
	files?: ArtifactFile[];
}

export interface StreamingArtifact {
	artifactId: string;
	type: ArtifactType | null;
	title: string | null;
	language: string | null;
	content: string;
	isComplete: boolean;
	threadId: string;
}

export interface ArtifactStreamEvent {
	id: string;
	type?: string | null;
	title: string | undefined;
	language: string | undefined;
	contentDelta: string | undefined;
	version: number | 'complete' | undefined;
}

export interface ArtifactVersionSummary {
	id: string;
	artifactId: string;
	version: number;
	title: string | null;
	createdBy: string;
	createdAt: string;
}

export interface ArtifactVersionCreateResponse {
	version: number;
	artifactId: string;
	createdAt: string;
}

export type CanvasMode = 'hidden' | 'docked' | 'maximized' | 'minimized';
