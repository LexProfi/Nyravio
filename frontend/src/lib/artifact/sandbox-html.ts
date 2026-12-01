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
 * Centralized sandbox document builder for artifact previews.
 *
 * Security model:
 * - All artifact content is rendered inside `<iframe sandbox="allow-scripts">`.
 *   The absence of `allow-same-origin` gives the iframe an opaque origin,
 *   isolating it from the parent document's cookies, storage, and DOM.
 * - A CSP meta tag inside the srcdoc blocks network requests (`connect-src 'none'`)
 *   and form submissions (`form-action 'none'`), preventing data exfiltration.
 * - Communication uses postMessage with `e.source` identity validation
 *   (origin-checking is not applicable for opaque-origin sandboxed frames).
 */

const CLOSE_SCRIPT = '<' + '/script>';

/**
 * CSP meta tag for sandboxed artifact documents. Allows inline scripts and
 * eval (needed for user-authored interactive artifacts) but blocks all
 * network connectivity and form submissions.
 */
export const SANDBOX_CSP_META =
	`<meta http-equiv="Content-Security-Policy" content="` +
	`default-src 'unsafe-inline' 'unsafe-eval' data: blob:; ` +
	`connect-src 'none'; ` +
	`form-action 'none'">`;

/**
 * Builds a theme initialization script that sets data-theme on the document
 * and notifies the parent that the content has rendered.
 */
export function buildThemeInitScript(theme: 'dark' | 'light'): string {
	return (
		`<script>` +
		`document.documentElement.setAttribute('data-theme','${theme}');` +
		`document.documentElement.style.colorScheme='${theme}';` +
		`try{window.parent.postMessage({type:'nyravio:rendered'},'*')}catch(e){}` +
		`window.addEventListener('message',function(e){` +
		`if(e.data&&e.data.type==='nyravio:theme'){` +
		`document.documentElement.setAttribute('data-theme',e.data.theme);` +
		`document.documentElement.style.colorScheme=e.data.theme;}});` +
		CLOSE_SCRIPT
	);
}

/**
 * Builds a theme listener script that also updates background and text colors.
 */
export function buildThemeListenerScript(): string {
	return (
		`<script>` +
		`try{window.parent.postMessage({type:'nyravio:rendered'},'*')}catch(e){}` +
		`window.addEventListener('message',function(e){` +
		`if(e.data&&e.data.type==='nyravio:theme'){` +
		`document.documentElement.setAttribute('data-theme',e.data.theme);` +
		`document.documentElement.style.colorScheme=e.data.theme;` +
		`var bg=e.data.theme==='dark'?'#1a1a2e':'#ffffff';` +
		`var fg=e.data.theme==='dark'?'#e0e0e0':'#1a1a2e';` +
		`document.body.style.background=bg;document.body.style.color=fg;}});` +
		CLOSE_SCRIPT
	);
}

/**
 * Wraps HTML fragment content in a full document with CSP, base styles,
 * and theme support for sandboxed iframe rendering.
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
		SANDBOX_CSP_META +
		`<style>*,*::before,*::after{box-sizing:border-box}` +
		`html,body{margin:0;padding:0;min-height:100vh;` +
		`font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;` +
		`background:${bgColor};color:${textColor}}</style></head><body>` +
		fragment +
		buildThemeListenerScript() +
		`</body></html>`
	);
}

/**
 * Injects CSP and theme scripts into a full HTML document's head.
 */
export function injectIntoFullHtml(html: string, theme: 'dark' | 'light'): string {
	const themeScript = buildThemeInitScript(theme);
	return html.replace(/<head([^>]*)>/i, `<head$1>${SANDBOX_CSP_META}${themeScript}`);
}

/**
 * Injects CSP, init script, and theme listener into a full HTML document.
 * Used when the HTML already has theme support but needs CSP and bridge scripts.
 */
export function injectIntoFullHtmlWithListener(html: string, theme: 'dark' | 'light'): string {
	const initScript =
		`<script>` +
		`document.documentElement.setAttribute('data-theme','${theme}');` +
		`document.documentElement.style.colorScheme='${theme}';` +
		CLOSE_SCRIPT;
	const listener = buildThemeListenerScript();
	return html.replace(/<head([^>]*)>/i, `<head$1>${SANDBOX_CSP_META}${initScript}${listener}`);
}
