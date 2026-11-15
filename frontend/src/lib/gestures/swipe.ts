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

export interface SwipeOptions {
	onSwipeRight?: () => void;
	onSwipeLeft?: () => void;
	threshold?: number;
	edgeWidth?: number;
}

const DEFAULT_THRESHOLD = 60;
const DEFAULT_EDGE_WIDTH = 30;
const MAX_Y_DRIFT = 80;

export function createSwipeListener(
	target: HTMLElement | Window,
	options: SwipeOptions
): () => void {
	const threshold = options.threshold ?? DEFAULT_THRESHOLD;
	const edgeWidth = options.edgeWidth ?? DEFAULT_EDGE_WIDTH;

	let startX = 0;
	let startY = 0;
	let tracking = false;

	function onTouchStart(e: TouchEvent) {
		if (e.touches.length !== 1) return;
		const touch = e.touches[0];
		startX = touch.clientX;
		startY = touch.clientY;

		const needsEdge = !!options.onSwipeRight;
		if (needsEdge && startX > edgeWidth) {
			tracking = false;
			return;
		}

		tracking = true;
	}

	function onTouchEnd(e: TouchEvent) {
		if (!tracking) return;
		tracking = false;

		const touch = e.changedTouches[0];
		if (!touch) return;

		const dx = touch.clientX - startX;
		const dy = Math.abs(touch.clientY - startY);

		if (dy > MAX_Y_DRIFT) return;

		if (dx > threshold && options.onSwipeRight) {
			options.onSwipeRight();
		} else if (dx < -threshold && options.onSwipeLeft) {
			options.onSwipeLeft();
		}
	}

	const el = target as EventTarget;
	el.addEventListener('touchstart', onTouchStart as EventListener, { passive: true });
	el.addEventListener('touchend', onTouchEnd as EventListener, { passive: true });

	return () => {
		el.removeEventListener('touchstart', onTouchStart as EventListener);
		el.removeEventListener('touchend', onTouchEnd as EventListener);
	};
}
