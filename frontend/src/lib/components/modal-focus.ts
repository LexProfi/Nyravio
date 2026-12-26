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

// Scope keyboard handling to the dialog that owns focus. A nested dialog
// consumes Escape before it can reach a parent dialog or window shortcut.
export function modalFocus(node: HTMLElement, close: () => void) {
	const opener = document.activeElement;
	const controls = () =>
		Array.from(
			node.querySelectorAll<HTMLElement>(
				'button:enabled, input:enabled:not([type="hidden"]), select:enabled, textarea:enabled, a[href], [tabindex="0"]'
			)
		).filter((el) => el.tabIndex >= 0 && !el.closest('[hidden], [inert]'));
	const initial = node.querySelector<HTMLElement>('[data-initial-focus]') ?? controls()[0] ?? node;
	initial.focus({ preventScroll: true });
	function handleKey(event: KeyboardEvent) {
		if (event.defaultPrevented || event.isComposing) return;
		if (event.key === 'Escape') {
			event.stopPropagation();
			event.preventDefault();
			close();
		} else if (event.key === 'Tab') {
			const items = controls();
			const first = items[0] ?? node;
			const last = items.at(-1) ?? node;
			if (
				document.activeElement === node ||
				document.activeElement === (event.shiftKey ? first : last)
			) {
				event.preventDefault();
				(event.shiftKey ? last : first).focus();
			}
		}
	}
	node.addEventListener('keydown', handleKey);
	return {
		destroy() {
			node.removeEventListener('keydown', handleKey);
			if (
				opener instanceof HTMLElement &&
				opener.isConnected &&
				(node.contains(document.activeElement) || document.activeElement === document.body)
			)
				opener.focus({ preventScroll: true });
		}
	};
}

export function modalOverlay(node: HTMLElement, close: () => void) {
	const focus = modalFocus(node, close);
	function handleBackdrop(event: MouseEvent) {
		if (event.target === node) close();
	}
	node.addEventListener('click', handleBackdrop);
	return {
		destroy() {
			node.removeEventListener('click', handleBackdrop);
			focus.destroy();
		}
	};
}
