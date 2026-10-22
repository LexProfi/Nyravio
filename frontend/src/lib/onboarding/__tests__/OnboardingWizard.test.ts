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
import { describe, it, expect, vi, afterEach, beforeEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/svelte';

let mockIsActive = true;
let mockCurrentStep = 'welcome';
let mockCurrentStepIndex = 0;
let mockProgress = { current: 1, total: 5 };

vi.mock('#lib/onboarding/store.svelte.ts', () => ({
	onboardingStore: {
		get isActive() {
			return mockIsActive;
		},
		get currentStep() {
			return mockCurrentStep;
		},
		get currentStepIndex() {
			return mockCurrentStepIndex;
		},
		get progress() {
			return mockProgress;
		},
		completeStep: vi.fn(),
		nextStep: vi.fn(),
		previousStep: vi.fn(),
		skipStep: vi.fn(),
		skipAll: vi.fn(),
		completeOnboarding: vi.fn()
	}
}));

vi.mock('#lib/stores/reducedMotion.svelte.ts', () => ({
	reducedMotionStore: {
		get active() {
			return true;
		}
	}
}));

const { onboardingStore } = await import('#lib/onboarding/store.svelte.ts');

import OnboardingWizard from '../OnboardingWizard.svelte';

afterEach(() => {
	cleanup();
});

beforeEach(() => {
	mockIsActive = true;
	mockCurrentStep = 'welcome';
	mockCurrentStepIndex = 0;
	mockProgress = { current: 1, total: 5 };
	vi.clearAllMocks();
});

describe('OnboardingWizard', () => {
	it('renders nothing when isActive is false', () => {
		mockIsActive = false;
		const { container } = render(OnboardingWizard);
		expect(container.querySelector('[role="dialog"]')).toBeNull();
	});

	it('renders dialog with role="dialog" and aria-modal when isActive is true', () => {
		const { container } = render(OnboardingWizard);
		const dialog = container.querySelector('[role="dialog"]');
		expect(dialog).toBeTruthy();
		expect(dialog?.getAttribute('aria-modal')).toBe('true');
	});

	it('shows progress indicator text "1 of 5"', () => {
		render(OnboardingWizard);
		expect(screen.getByText('1 of 5')).toBeTruthy();
	});

	it('shows Skip button', () => {
		render(OnboardingWizard);
		expect(screen.getByText('Skip')).toBeTruthy();
	});

	it('calls skipAll on Escape key', async () => {
		render(OnboardingWizard);
		await fireEvent.keyDown(document, { key: 'Escape' });
		expect(onboardingStore.skipAll).toHaveBeenCalledOnce();
	});

	it('has progress bar element', () => {
		const { container } = render(OnboardingWizard);
		expect(container.querySelector('.progress-bar')).toBeTruthy();
	});
});
