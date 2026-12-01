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

/**
 * Sandbox document utilities for artifact previews.
 *
 * Security model:
 * - Artifact content renders inside an iframe that loads /_sandbox/runtime.html
 *   via HTTP, receiving its own Content-Security-Policy from the HTTP response.
 * - The iframe has sandbox="allow-scripts" (no allow-same-origin), giving it
 *   an opaque origin isolated from parent cookies, storage, and DOM.
 * - Content is delivered via postMessage after the sandbox runtime signals
 *   readiness. The runtime writes the HTML via document.open/write/close —
 *   the HTTP CSP persists through document replacement.
 * - No CSP meta tags are injected into user HTML. The HTTP header is the
 *   sole authority for the security policy.
 * - Multi-file resource resolution (DOMParser) runs inside the sandbox where
 *   connect-src 'none' prevents any network side-effects (R4-11).
 */

/** Path to the HTTP-served sandbox runtime document. */
export const SANDBOX_RUNTIME_URL = '/_sandbox/runtime.html';

/**
 * Wraps an HTML fragment in a minimal document structure for sandbox rendering.
 * No scripts or CSP are injected — the sandbox runtime handles theme, render
 * signaling, and security policy via HTTP headers.
 */
export function wrapFragmentHtml(
	fragment: string,
	theme: 'dark' | 'light',
	bgColor: string,
	textColor: string
): string {
	return (
		`<!DOCTYPE html>` +
		`<html data-theme="${theme}" style="color-scheme:${theme}">` +
		`<head><meta charset="utf-8">` +
		`<meta name="viewport" content="width=device-width,initial-scale=1">` +
		`<style>*,*::before,*::after{box-sizing:border-box}` +
		`html,body{margin:0;padding:0;min-height:100vh;` +
		`font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;` +
		`background:${bgColor};color:${textColor}}</style></head><body>` +
		fragment +
		`</body></html>`
	);
}
