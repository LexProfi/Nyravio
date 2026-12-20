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

export async function downloadSvgPng(source: string, filename: string): Promise<void> {
	const root = new DOMParser().parseFromString(source, 'image/svg+xml').documentElement;
	if (root.localName !== 'svg') throw new Error('Invalid SVG');
	root.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
	const box = root.getAttribute('viewBox')?.trim().split(/[ ,]+/).map(Number);
	const width = box?.[2] || parseFloat(root.getAttribute('width') ?? '') || 300;
	const height = box?.[3] || parseFloat(root.getAttribute('height') ?? '') || 150;
	const scale = Math.min(2, 4096 / Math.max(width, height));
	const canvas = document.createElement('canvas');
	canvas.width = Math.max(1, Math.round(width * scale));
	canvas.height = Math.max(1, Math.round(height * scale));
	root.setAttribute('width', String(canvas.width));
	root.setAttribute('height', String(canvas.height));
	const image = new Image();
	// Chromium restricts canvas readback for blob URLs containing Mermaid HTML labels.
	image.src =
		'data:image/svg+xml;charset=utf-8,' +
		encodeURIComponent(new XMLSerializer().serializeToString(root));
	await image.decode();
	const ctx = canvas.getContext('2d');
	if (!ctx) throw new Error('Canvas unavailable');
	ctx.drawImage(image, 0, 0, canvas.width, canvas.height);
	const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/png'));
	if (!blob) throw new Error('PNG encoding failed');
	const link = document.createElement('a');
	link.href = URL.createObjectURL(blob);
	link.download = filename;
	link.click();
	setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}
