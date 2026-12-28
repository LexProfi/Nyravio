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
import { browserPreferences } from '#lib/stores/browser-preferences.ts';

import { modelStore } from '#lib/model/store.svelte.ts';
import { chatStore } from '#lib/chat/store.svelte.ts';
import { authService } from '#lib/auth/service.svelte.ts';
import { preferencesStore } from '#lib/stores/preferences.svelte.ts';
import {
	ONBOARDING_STEPS,
	ADMIN_ONLY_STEPS,
	type OnboardingStep,
	type OnboardingProgress
} from './types.ts';
import { registerSessionStore } from '#lib/session/registry.ts';

const STORAGE_PREFIX = 'nyravio_onboarding';
const COMPLETED_PREFIX = 'nyravio_onboarding_completed';

function storageKey(): string {
	const uid = authService.user?.id;
	return uid ? `${STORAGE_PREFIX}_${uid}` : STORAGE_PREFIX;
}

function completedKey(): string {
	const uid = authService.user?.id;
	return uid ? `${COMPLETED_PREFIX}_${uid}` : COMPLETED_PREFIX;
}

let isActive: boolean = $state(false);
let currentStepIndex: number = $state(0);
let completedSteps: Set<OnboardingStep> = $state(new Set());
let skippedSteps: Set<OnboardingStep> = $state(new Set());
let completedAt: string | null = $state(null);
let dismissedAt: string | null = $state(null);

function isAdmin(): boolean {
	const role = authService.user?.role;
	return role === 'ADMIN' || role === 'SYSTEM_ADMIN';
}

function isStepApplicable(step: OnboardingStep): boolean {
	if (step === 'model-selection')
		return ['loading', 'error', 'ready'].includes(modelStore.readiness);
	if (step === 'register-model') {
		// Keep the form mounted through the catalog refresh after the first registration.
		const pending =
			ONBOARDING_STEPS[currentStepIndex] === step &&
			['loading', 'error'].includes(modelStore.readiness);
		return (
			isAdmin() && (pending || ['register', 'ready', 'unroutable'].includes(modelStore.readiness))
		);
	}
	if (ADMIN_ONLY_STEPS.has(step)) {
		return isAdmin();
	}
	return true;
}

function applicableSteps(): OnboardingStep[] {
	return ONBOARDING_STEPS.filter(isStepApplicable);
}

function currentStep(): OnboardingStep {
	// An in-flight catalog can settle while the wizard is open. Project the
	// cursor onto the next valid step without scheduling an extra navigation.
	return (
		ONBOARDING_STEPS.find((step, i) => i >= currentStepIndex && isStepApplicable(step)) ??
		'first-conversation'
	);
}

function isComplete(): boolean {
	return completedAt !== null || dismissedAt !== null;
}

function progress(): { current: number; total: number } {
	const steps = ONBOARDING_STEPS.filter((step) => isAdmin() || !ADMIN_ONLY_STEPS.has(step));
	const current = steps.indexOf(currentStep());
	return { current: Math.max(current, 0) + 1, total: steps.length };
}

function detectFirstRun(): void {
	const alreadyCompleted = browserPreferences.getItem(completedKey()) === 'true';
	if (alreadyCompleted) return;

	loadProgress();
	if (isComplete()) return;

	const hasNoConversations = chatStore.threads.length === 0;
	if (hasNoConversations) {
		startWizard();
	}
}

function startWizard(): void {
	loadProgress();
	if (isComplete()) {
		resetProgress();
	}
	if (completedSteps.size > 0 || skippedSteps.size > 0) {
		const lastCompleted = findResumeIndex();
		currentStepIndex = lastCompleted;
	} else {
		currentStepIndex = 0;
	}
	currentStepIndex = ONBOARDING_STEPS.indexOf(currentStep());
	isActive = true;
}

function findResumeIndex(): number {
	for (let i = 0; i < ONBOARDING_STEPS.length; i++) {
		const step = ONBOARDING_STEPS[i];
		if (!completedSteps.has(step) && !skippedSteps.has(step) && isStepApplicable(step)) {
			return i;
		}
	}
	return 0;
}

function nextStep(): void {
	const steps = applicableSteps();
	const next = steps[steps.indexOf(currentStep()) + 1];
	if (!next) {
		completeOnboarding();
		return;
	}
	currentStepIndex = ONBOARDING_STEPS.indexOf(next);
	if (isActive) persistProgress();
}

function previousStep(): void {
	const steps = applicableSteps();
	const previous = steps[steps.indexOf(currentStep()) - 1];
	if (previous) currentStepIndex = ONBOARDING_STEPS.indexOf(previous);
}

function skipStep(): void {
	const step = currentStep();
	skippedSteps = new Set([...skippedSteps, step]);
	nextStep();
}

function skipAll(): void {
	dismissedAt = new Date().toISOString();
	isActive = false;
	persistProgress();
	markCompleted();
	persistDefaultPreferences();
}

function completeStep(step: OnboardingStep): void {
	completedSteps = new Set([...completedSteps, step]);
	persistProgress();
}

function completeOnboarding(): void {
	completedAt = new Date().toISOString();
	isActive = false;
	persistProgress();
	markCompleted();
	persistDefaultPreferences();
}

function persistDefaultPreferences(): void {
	if (preferencesStore.preferences.verbosity == null) {
		void preferencesStore.update({
			autoRoutingEnabled: true,
			verbosity: 'BALANCED',
			formality: 'NEUTRAL',
			codeStyle: 'STANDARD'
		});
	}
}

function restartOnboarding(): void {
	resetProgress();
	try {
		localStorage.removeItem(completedKey());
	} catch {
		// non-fatal
	}
	startWizard();
}

function resetProgress(): void {
	currentStepIndex = 0;
	completedSteps = new Set();
	skippedSteps = new Set();
	completedAt = null;
	dismissedAt = null;
}

function markCompleted(): void {
	try {
		localStorage.setItem(completedKey(), 'true');
	} catch {
		// non-fatal
	}
}

function persistProgress(): void {
	const data: OnboardingProgress = {
		completedSteps: [...completedSteps],
		skippedSteps: [...skippedSteps],
		currentStep: currentStep(),
		completedAt,
		dismissedAt
	};
	try {
		localStorage.setItem(storageKey(), JSON.stringify(data));
	} catch {
		// non-fatal
	}
}

function loadProgress(): void {
	try {
		const stored = localStorage.getItem(storageKey());
		if (!stored) return;
		const data: OnboardingProgress = JSON.parse(stored);
		completedSteps = new Set(data.completedSteps ?? []);
		skippedSteps = new Set(data.skippedSteps ?? []);
		completedAt = data.completedAt ?? null;
		dismissedAt = data.dismissedAt ?? null;
		if (data.currentStep) {
			const idx = ONBOARDING_STEPS.indexOf(data.currentStep);
			if (idx >= 0) currentStepIndex = idx;
		}
	} catch {
		// non-fatal
	}
}

function clearOnLogout(): void {
	isActive = false;
	resetProgress();
}

registerSessionStore(clearOnLogout);

export const onboardingStore = {
	get isActive() {
		return isActive;
	},
	get currentStep() {
		return currentStep();
	},
	get currentStepIndex() {
		return ONBOARDING_STEPS.indexOf(currentStep());
	},
	get isComplete() {
		return isComplete();
	},
	get progress() {
		return progress();
	},
	get completedSteps() {
		return completedSteps;
	},
	get skippedSteps() {
		return skippedSteps;
	},
	get isAdmin() {
		return isAdmin();
	},
	isStepApplicable,
	detectFirstRun,
	startWizard,
	nextStep,
	previousStep,
	skipStep,
	skipAll,
	completeStep,
	completeOnboarding,
	restartOnboarding,
	clearOnLogout
};
