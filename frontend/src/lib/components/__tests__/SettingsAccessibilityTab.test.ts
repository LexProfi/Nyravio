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

// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, cleanup, fireEvent } from '@testing-library/svelte';
import SettingsAccessibilityTab from '../SettingsAccessibilityTab.svelte';

const { setPreferenceMock } = vi.hoisted(() => ({
	setPreferenceMock: vi.fn()
}));

const { setScaleMock } = vi.hoisted(() => ({
	setScaleMock: vi.fn()
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: {
		get active() {
			return false;
		},
		get preference() {
			return 'auto';
		},
		get osPrefers() {
			return false;
		},
		setPreference: setPreferenceMock,
		initialize: vi.fn(),
		clearOnLogout: vi.fn()
	}
}));

vi.mock('#lib/stores/fontScale.svelte.ts', () => ({
	fontScaleStore: {
		get scale() {
			return 'medium';
		},
		get factor() {
			return 1.0;
		},
		setScale: setScaleMock,
		initialize: vi.fn(),
		clearOnLogout: vi.fn()
	}
}));

if (typeof Element.prototype.animate === 'undefined') {
	Element.prototype.animate = vi.fn().mockReturnValue({ onfinish: null, cancel: vi.fn() });
}

beforeEach(() => {
	vi.clearAllMocks();
});

afterEach(() => {
	cleanup();
});

describe('SettingsAccessibilityTab', () => {
	it('renders reduced motion section with three options', () => {
		render(SettingsAccessibilityTab);
		expect(screen.getByText('Reduced motion')).toBeTruthy();
		expect(screen.getByText('Auto')).toBeTruthy();
		expect(screen.getByText('Always reduce')).toBeTruthy();
		expect(screen.getByText('Never reduce')).toBeTruthy();
	});

	it('renders font size section with four options', () => {
		render(SettingsAccessibilityTab);
		expect(screen.getByText('Font size')).toBeTruthy();
		expect(screen.getByText('Small')).toBeTruthy();
		expect(screen.getByText('Medium')).toBeTruthy();
		expect(screen.getByText('Large')).toBeTruthy();
		expect(screen.getByText('Extra large')).toBeTruthy();
	});

	it('renders motion status text for auto mode with no OS preference', () => {
		render(SettingsAccessibilityTab);
		expect(
			screen.getByText('Your OS has no motion preference — animations are enabled.')
		).toBeTruthy();
	});

	it('renders font size note text', () => {
		render(SettingsAccessibilityTab);
		expect(
			screen.getByText(
				'Font size changes take effect immediately and affect the entire application interface.'
			)
		).toBeTruthy();
	});

	it('renders reset to defaults link', () => {
		render(SettingsAccessibilityTab);
		expect(screen.getByText('Reset to defaults')).toBeTruthy();
	});

	it('renders all radio groups with proper ARIA roles', () => {
		render(SettingsAccessibilityTab);
		const groups = screen.getAllByRole('radiogroup');
		expect(groups.length).toBe(2);
	});

	it('renders radio inputs for reduced motion', () => {
		render(SettingsAccessibilityTab);
		const radios = screen.getAllByRole('radio');
		const motionRadios = radios.filter((r) => (r as HTMLInputElement).name === 'reducedMotion');
		expect(motionRadios.length).toBe(3);
	});

	it('renders radio inputs for font scale', () => {
		render(SettingsAccessibilityTab);
		const radios = screen.getAllByRole('radio');
		const fontRadios = radios.filter((r) => (r as HTMLInputElement).name === 'fontScale');
		expect(fontRadios.length).toBe(4);
	});

	it('renders section descriptions', () => {
		render(SettingsAccessibilityTab);
		expect(
			screen.getByText(
				'Control whether animations and transitions are shown throughout the interface.'
			)
		).toBeTruthy();
		expect(
			screen.getByText(
				'Adjust the text size across the entire interface. This scales all elements proportionally.'
			)
		).toBeTruthy();
	});

	it('renders motion status with aria-live', () => {
		render(SettingsAccessibilityTab);
		const statusElements = screen.getAllByRole('status');
		expect(statusElements.length).toBeGreaterThanOrEqual(1);
	});

	it('renders radio option descriptions for font scale', () => {
		render(SettingsAccessibilityTab);
		expect(screen.getByText('87.5% — compact view')).toBeTruthy();
		expect(screen.getByText('100% — default size')).toBeTruthy();
		expect(screen.getByText('125% — increased readability')).toBeTruthy();
		expect(screen.getByText('150% — maximum readability')).toBeTruthy();
	});

	it('renders radio option descriptions for reduced motion', () => {
		render(SettingsAccessibilityTab);
		expect(screen.getByText('Follow your operating system preference')).toBeTruthy();
		expect(screen.getByText('Minimize all animations and transitions')).toBeTruthy();
		expect(screen.getByText('Keep all animations enabled')).toBeTruthy();
	});

	it('calls setPreference when a reduced motion radio is changed', async () => {
		render(SettingsAccessibilityTab);
		const radios = screen.getAllByRole('radio');
		const reduceRadio = radios.find(
			(r) =>
				(r as HTMLInputElement).name === 'reducedMotion' &&
				(r as HTMLInputElement).value === 'reduce'
		)!;
		await fireEvent.click(reduceRadio);
		expect(setPreferenceMock).toHaveBeenCalledWith('reduce');
	});

	it('calls setScale when a font size radio is changed', async () => {
		render(SettingsAccessibilityTab);
		const radios = screen.getAllByRole('radio');
		const largeRadio = radios.find(
			(r) =>
				(r as HTMLInputElement).name === 'fontScale' && (r as HTMLInputElement).value === 'large'
		)!;
		await fireEvent.click(largeRadio);
		expect(setScaleMock).toHaveBeenCalledWith('large');
	});

	it('shows confirm dialog when reset is clicked', async () => {
		render(SettingsAccessibilityTab);
		await fireEvent.click(screen.getByText('Reset to defaults'));
		expect(screen.getByText('Reset accessibility settings')).toBeTruthy();
	});
});
