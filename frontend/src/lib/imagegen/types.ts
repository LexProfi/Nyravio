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

export const GENERATE_IMAGE_TOOL = 'generate_image';

export interface GeneratedImageInfo {
	imageId: string;
	url: string;
	mimeType: string;
	width: number;
	height: number;
	byteSize: number;
	revisedPrompt?: string;
}

export interface ImageToolResult {
	status: 'success' | 'partial';
	imageCount: number;
	images: GeneratedImageInfo[];
}

export function parseImageToolResult(result: string): ImageToolResult | null {
	try {
		const parsed = JSON.parse(result);
		if (
			typeof parsed !== 'object' ||
			parsed === null ||
			!['success', 'partial'].includes(parsed.status) ||
			!Array.isArray(parsed.images) ||
			parsed.images.length === 0 ||
			parsed.images.length > 10 ||
			parsed.images.length !== parsed.imageCount ||
			new Set(parsed.images.map((i: GeneratedImageInfo) => i.imageId)).size !== parsed.images.length
		) {
			return null;
		}
		for (const img of parsed.images) {
			if (
				typeof img.imageId !== 'string' ||
				!/^[A-Za-z0-9_-]{1,128}$/.test(img.imageId) ||
				img.imageId in Object.prototype ||
				typeof img.url !== 'string' ||
				typeof img.mimeType !== 'string' ||
				!Number.isSafeInteger(img.width) ||
				img.width <= 0 ||
				!Number.isSafeInteger(img.height) ||
				img.height <= 0 ||
				typeof img.byteSize !== 'number'
			) {
				return null;
			}
		}
		return parsed as ImageToolResult;
	} catch {
		return null;
	}
}
