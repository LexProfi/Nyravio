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

export type OnboardingStep =
	| 'welcome'
	| 'model-selection'
	| 'theme'
	| 'key-concepts'
	| 'first-conversation';

export interface OnboardingProgress {
	completedSteps: OnboardingStep[];
	skippedSteps: OnboardingStep[];
	currentStep: OnboardingStep | null;
	completedAt: string | null;
	dismissedAt: string | null;
}

export const ONBOARDING_STEPS: OnboardingStep[] = [
	'welcome',
	'model-selection',
	'theme',
	'key-concepts',
	'first-conversation'
];

export const STEP_LABELS: Record<OnboardingStep, string> = {
	welcome: 'Welcome',
	'model-selection': 'Default model',
	theme: 'Theme',
	'key-concepts': 'Key concepts',
	'first-conversation': 'First conversation'
};
