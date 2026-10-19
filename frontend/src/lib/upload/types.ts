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

export type UploadState = 'pending' | 'uploading' | 'ready' | 'failed' | 'cancelled';

export interface FileAttachment {
	localId: string;
	file: File;
	name: string;
	size: number;
	contentType: string;
	state: UploadState;
	progress: number;
	speed: number;
	error: string | null;
	serverId: string | null;
	thumbnailUrl: string | null;
}

export interface AttachmentInfo {
	fileId: string;
	originalFilename: string;
	fileSize: number;
	contentType: string;
}

export interface FileUploadResponse {
	id: string;
	originalFilename: string;
	fileSize: number;
	contentType: string;
	status: string;
	createdAt: string;
}

export const MAX_FILE_SIZE = 100 * 1024 * 1024;
export const MAX_FILES_PER_MESSAGE = 10;

const IMAGE_TYPES = new Set([
	'image/png',
	'image/jpeg',
	'image/gif',
	'image/webp',
	'image/svg+xml'
]);

export function isImageType(contentType: string): boolean {
	return IMAGE_TYPES.has(contentType);
}

export function formatFileSize(bytes: number): string {
	if (bytes < 1024) return `${bytes} B`;
	if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
	return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function getFileTypeIcon(contentType: string): string {
	if (isImageType(contentType)) return 'image';
	if (contentType === 'application/pdf') return 'pdf';
	if (contentType.startsWith('audio/')) return 'audio';
	if (contentType.startsWith('video/')) return 'video';
	if (
		contentType.startsWith('text/') ||
		contentType === 'application/json' ||
		contentType === 'application/xml'
	)
		return 'code';
	return 'file';
}
