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

import { describe, it, expect } from 'vitest';
import { parseImageToolResult } from '../types';

describe('parseImageToolResult', () => {
	it('parses valid single-image result', () => {
		const json = JSON.stringify({
			status: 'success',
			imageCount: 1,
			images: [
				{
					imageId: 'img-001',
					url: '/api/images/img-001',
					mimeType: 'image/png',
					width: 1024,
					height: 1024,
					byteSize: 512000,
					revisedPrompt: 'A detailed cat'
				}
			]
		});

		const result = parseImageToolResult(json);
		expect(result).not.toBeNull();
		expect(result!.status).toBe('success');
		expect(result!.imageCount).toBe(1);
		expect(result!.images).toHaveLength(1);
		expect(result!.images[0].imageId).toBe('img-001');
		expect(result!.images[0].url).toBe('/api/images/img-001');
		expect(result!.images[0].mimeType).toBe('image/png');
		expect(result!.images[0].width).toBe(1024);
		expect(result!.images[0].height).toBe(1024);
		expect(result!.images[0].byteSize).toBe(512000);
		expect(result!.images[0].revisedPrompt).toBe('A detailed cat');
	});

	it('parses multi-image result', () => {
		const json = JSON.stringify({
			status: 'success',
			imageCount: 2,
			images: [
				{
					imageId: 'img-001',
					url: '/api/images/img-001',
					mimeType: 'image/png',
					width: 1024,
					height: 1024,
					byteSize: 512000
				},
				{
					imageId: 'img-002',
					url: '/api/images/img-002',
					mimeType: 'image/jpeg',
					width: 1024,
					height: 1792,
					byteSize: 480000
				}
			]
		});

		const result = parseImageToolResult(json);
		expect(result).not.toBeNull();
		expect(result!.images).toHaveLength(2);
		expect(result!.images[1].mimeType).toBe('image/jpeg');
	});

	it('returns null for invalid JSON', () => {
		expect(parseImageToolResult('not json')).toBeNull();
		expect(parseImageToolResult('{')).toBeNull();
		expect(parseImageToolResult('')).toBeNull();
	});

	it('returns null for non-success status', () => {
		const json = JSON.stringify({
			status: 'error',
			message: 'Rate limited'
		});
		expect(parseImageToolResult(json)).toBeNull();
	});

	it('returns null for missing images array', () => {
		const json = JSON.stringify({
			status: 'success',
			imageCount: 0
		});
		expect(parseImageToolResult(json)).toBeNull();
	});

	it('returns null for empty images array', () => {
		const json = JSON.stringify({
			status: 'success',
			imageCount: 0,
			images: []
		});
		expect(parseImageToolResult(json)).toBeNull();
	});

	it('returns null when image entry has missing required fields', () => {
		const json = JSON.stringify({
			status: 'success',
			imageCount: 1,
			images: [
				{
					imageId: 'img-001',
					url: '/api/images/img-001'
					// missing mimeType, width, height, byteSize
				}
			]
		});
		expect(parseImageToolResult(json)).toBeNull();
	});

	it('returns null for non-object input', () => {
		expect(parseImageToolResult('"just a string"')).toBeNull();
		expect(parseImageToolResult('42')).toBeNull();
		expect(parseImageToolResult('null')).toBeNull();
		expect(parseImageToolResult('true')).toBeNull();
	});

	it('accepts image without revisedPrompt (optional field)', () => {
		const json = JSON.stringify({
			status: 'success',
			imageCount: 1,
			images: [
				{
					imageId: 'img-001',
					url: '/api/images/img-001',
					mimeType: 'image/webp',
					width: 1792,
					height: 1024,
					byteSize: 320000
				}
			]
		});

		const result = parseImageToolResult(json);
		expect(result).not.toBeNull();
		expect(result!.images[0].revisedPrompt).toBeUndefined();
	});
});
