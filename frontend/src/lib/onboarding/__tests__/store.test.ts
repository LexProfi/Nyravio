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

import { describe, it, expect, vi, beforeEach } from 'vitest';

let mockThreads: { id: string; title: string }[] = [];

vi.mock('#lib/chat/store.svelte.ts', () => ({
	chatStore: {
		get threads() {
			return mockThreads;
		}
	}
}));

const { onboardingStore } = await import('../store.svelte.ts');

describe('onboardingStore', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		mockThreads = [];
		localStorage.clear();
		onboardingStore.clearOnLogout();
	});

	describe('initial state', () => {
		it('isActive is false', () => {
			expect(onboardingStore.isActive).toBe(false);
		});

		it('isComplete is false', () => {
			expect(onboardingStore.isComplete).toBe(false);
		});
	});

	describe('restartOnboarding', () => {
		it('sets isActive to true', () => {
			onboardingStore.restartOnboarding();
			expect(onboardingStore.isActive).toBe(true);
		});

		it('currentStep is welcome after restart', () => {
			onboardingStore.restartOnboarding();
			expect(onboardingStore.currentStep).toBe('welcome');
		});
	});

	describe('nextStep', () => {
		it('advances currentStepIndex', () => {
			onboardingStore.restartOnboarding();
			expect(onboardingStore.currentStepIndex).toBe(0);
			onboardingStore.nextStep();
			expect(onboardingStore.currentStepIndex).toBe(1);
		});
	});

	describe('previousStep', () => {
		it('decrements currentStepIndex', () => {
			onboardingStore.restartOnboarding();
			onboardingStore.nextStep();
			expect(onboardingStore.currentStepIndex).toBe(1);
			onboardingStore.previousStep();
			expect(onboardingStore.currentStepIndex).toBe(0);
		});
	});

	describe('skipAll', () => {
		it('sets isActive to false', () => {
			onboardingStore.restartOnboarding();
			expect(onboardingStore.isActive).toBe(true);
			onboardingStore.skipAll();
			expect(onboardingStore.isActive).toBe(false);
		});
	});

	describe('completeOnboarding', () => {
		it('sets isActive to false', () => {
			onboardingStore.restartOnboarding();
			expect(onboardingStore.isActive).toBe(true);
			onboardingStore.completeOnboarding();
			expect(onboardingStore.isActive).toBe(false);
		});
	});

	describe('clearOnLogout', () => {
		it('resets all state', () => {
			onboardingStore.restartOnboarding();
			onboardingStore.nextStep();
			onboardingStore.clearOnLogout();
			expect(onboardingStore.isActive).toBe(false);
			expect(onboardingStore.currentStepIndex).toBe(0);
			expect(onboardingStore.isComplete).toBe(false);
		});
	});

	describe('progress', () => {
		it('returns { current: 1, total: 5 } initially after restart', () => {
			onboardingStore.restartOnboarding();
			expect(onboardingStore.progress).toEqual({ current: 1, total: 5 });
		});
	});
});
