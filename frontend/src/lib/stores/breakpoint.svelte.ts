// Copyright 2026 Aleksandr Listopad
// SPDX-License-Identifier: Apache-2.0

export type Breakpoint = 'compact' | 'regular' | 'expanded' | 'wide';

const THRESHOLDS = {
	regular: '(min-width: 768px)',
	expanded: '(min-width: 1024px)',
	wide: '(min-width: 1440px)'
} as const;

let current: Breakpoint = $state('compact');

function resolve(regular: boolean, expanded: boolean, wide: boolean): Breakpoint {
	if (wide) return 'wide';
	if (expanded) return 'expanded';
	if (regular) return 'regular';
	return 'compact';
}

function initialize(): void {
	if (typeof window === 'undefined') return;

	const mqRegular = window.matchMedia(THRESHOLDS.regular);
	const mqExpanded = window.matchMedia(THRESHOLDS.expanded);
	const mqWide = window.matchMedia(THRESHOLDS.wide);

	function update() {
		current = resolve(mqRegular.matches, mqExpanded.matches, mqWide.matches);
	}

	update();

	mqRegular.addEventListener('change', update);
	mqExpanded.addEventListener('change', update);
	mqWide.addEventListener('change', update);
}

export const breakpointStore = {
	get current() {
		return current;
	},
	get isCompact() {
		return current === 'compact';
	},
	get isRegular() {
		return current === 'regular';
	},
	get isExpanded() {
		return current === 'expanded' || current === 'wide';
	},
	get isWide() {
		return current === 'wide';
	},
	get hasPersistentSidebar() {
		return current === 'expanded' || current === 'wide';
	},
	initialize
};
