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
import { mkdirSync, appendFileSync, writeFileSync } from 'node:fs';
import { basename } from 'node:path';
import type { Reporter, TestCase, TestResult, TestError } from '@playwright/test/reporter';

// Browser traces and raw errors can contain credentials, cookies and share URLs.
// Keep the failing source location and timings without recording request data.
export default class ProductionSummary implements Reporter {
	private file =
		'test-results/production-' +
		(process.env.E2E_SETUP ? 'setup' : process.env.E2E_PROVIDER ? 'journeys' : 'security') +
		'.jsonl';
	printsToStdio() {
		return true;
	}
	onBegin() {
		mkdirSync('test-results', { recursive: true });
		writeFileSync(this.file, '');
	}
	onTestEnd(test: TestCase, result: TestResult) {
		const location = result.error?.location ?? test.location;
		const summary = {
			test: test.title,
			status: result.status,
			ms: result.duration,
			file: basename(location.file),
			line: location.line
		};
		const line = JSON.stringify(summary);
		console.log(line);
		appendFileSync(this.file, line + '\n');
	}
	onError(error: TestError) {
		const at = error.location;
		console.error(
			'Playwright runner error',
			at ? basename(at.file) + ' line ' + at.line : 'before test completion'
		);
	}
}
