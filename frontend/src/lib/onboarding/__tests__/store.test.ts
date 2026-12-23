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
let mockUserRole = 'SYSTEM_ADMIN';

vi.mock('#lib/model/store.svelte.ts', () => ({ modelStore: { readiness: 'ready' } }));
vi.mock('#lib/chat/store.svelte.ts', () => ({
	chatStore: {
		get threads() {
			return mockThreads;
		}
	}
}));

vi.mock('#lib/auth/service.svelte.ts', () => ({
	authService: {
		get user() {
			return { id: 'u1', displayName: 'Test', role: mockUserRole };
		}
	}
}));

vi.mock('#lib/stores/preferences.svelte.ts', () => ({
	preferencesStore: {
		preferences: {
			verbosity: null,
			formality: null,
			codeStyle: null,
			autoRoutingEnabled: null,
			personalDefaultModelId: null,
			customInstructions: null,
			preferredResponseLanguage: null,
			maxCustomInstructionsLength: 2000
		},
		update: vi.fn()
	}
}));

const { onboardingStore } = await import('../store.svelte.ts');

describe('onboardingStore', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		mockThreads = [];
		mockUserRole = 'SYSTEM_ADMIN';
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

	describe('nextStep — admin user', () => {
		it('advances through all steps including admin-only', () => {
			mockUserRole = 'SYSTEM_ADMIN';
			onboardingStore.restartOnboarding();
			expect(onboardingStore.currentStep).toBe('welcome');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('connect-provider');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('register-model');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('model-selection');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('theme');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('key-concepts');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('first-conversation');
		});
	});

	describe('nextStep — regular user', () => {
		it('skips admin-only steps', () => {
			mockUserRole = 'USER';
			onboardingStore.restartOnboarding();
			expect(onboardingStore.currentStep).toBe('welcome');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('model-selection');
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('theme');
		});
	});

	describe('previousStep', () => {
		it('decrements currentStepIndex', () => {
			onboardingStore.restartOnboarding();
			onboardingStore.nextStep();
			expect(onboardingStore.currentStep).toBe('connect-provider');
			onboardingStore.previousStep();
			expect(onboardingStore.currentStep).toBe('welcome');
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

	describe('progress — admin', () => {
		it('returns total 7 for admin user', () => {
			mockUserRole = 'SYSTEM_ADMIN';
			onboardingStore.restartOnboarding();
			expect(onboardingStore.progress).toEqual({ current: 1, total: 7 });
		});
	});

	describe('progress — regular user', () => {
		it('returns total 5 for non-admin user', () => {
			mockUserRole = 'USER';
			onboardingStore.restartOnboarding();
			expect(onboardingStore.progress).toEqual({ current: 1, total: 5 });
		});
	});

	describe('isStepApplicable', () => {
		it('connect-provider is applicable for admin', () => {
			mockUserRole = 'ADMIN';
			expect(onboardingStore.isStepApplicable('connect-provider')).toBe(true);
		});

		it('connect-provider is not applicable for regular user', () => {
			mockUserRole = 'USER';
			expect(onboardingStore.isStepApplicable('connect-provider')).toBe(false);
		});

		it('register-model is applicable for admin', () => {
			mockUserRole = 'SYSTEM_ADMIN';
			expect(onboardingStore.isStepApplicable('register-model')).toBe(true);
		});

		it('register-model is not applicable for regular user', () => {
			mockUserRole = 'USER';
			expect(onboardingStore.isStepApplicable('register-model')).toBe(false);
		});

		it('welcome is applicable for all roles', () => {
			mockUserRole = 'USER';
			expect(onboardingStore.isStepApplicable('welcome')).toBe(true);
		});

		it('theme is applicable for all roles', () => {
			mockUserRole = 'USER';
			expect(onboardingStore.isStepApplicable('theme')).toBe(true);
		});
	});

	describe('isAdmin', () => {
		it('returns true for SYSTEM_ADMIN', () => {
			mockUserRole = 'SYSTEM_ADMIN';
			expect(onboardingStore.isAdmin).toBe(true);
		});

		it('returns true for ADMIN', () => {
			mockUserRole = 'ADMIN';
			expect(onboardingStore.isAdmin).toBe(true);
		});

		it('returns false for USER', () => {
			mockUserRole = 'USER';
			expect(onboardingStore.isAdmin).toBe(false);
		});
	});
});
