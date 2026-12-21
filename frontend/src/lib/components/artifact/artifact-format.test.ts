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

import { expect, it } from 'vitest';
import { artifactDownload, getArtifactTypeLabel } from './artifact-format';

it.each([
	['diagram', 'diagram', '.mmd', 'text/plain;charset=utf-8'],
	['interactive_component', 'component', '.html', 'text/html;charset=utf-8'],
	['image', 'image', '.png', 'image/png'],
	['vector_graphic', 'graphic', '.svg', 'image/svg+xml;charset=utf-8'],
	['rich_document', 'document', '.md', 'text/plain;charset=utf-8'],
	[null, 'artifact', '.txt', 'text/plain;charset=utf-8']
])(
	'resolves %s display and download metadata independently of code language',
	(type, label, extension, mime) => {
		expect(getArtifactTypeLabel(type)).toBe(label);
		expect(artifactDownload('a/b c', type, 'typescript')).toEqual({
			filename: 'a_b_c' + extension,
			mime
		});
	}
);

it('preserves language aliases, literal suffixes and unknown language fallback', () => {
	expect(artifactDownload(null, 'code', 'TypeScript').filename).toBe('artifact.ts');
	expect(artifactDownload('Build', 'code', 'makefile').filename).toBe('BuildMakefile');
	expect(artifactDownload('main', 'code', 'Zig').filename).toBe('main.zig');
});
