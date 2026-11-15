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
 * Trigger a brief haptic pulse on supported devices.
 * No-op on desktop or when the Vibration API is unavailable.
 */
export function hapticPulse(durationMs = 10): void {
	if (typeof navigator !== 'undefined' && navigator.vibrate) {
		navigator.vibrate(durationMs);
	}
}
