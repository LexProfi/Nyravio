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

// Synchronous theme detection to prevent flash of unstyled content (FOUC).
// Runs before SvelteKit hydration. Must stay external to avoid CSP unsafe-inline.
(function () {
	var t;
	try {
		t = localStorage.getItem('theme');
	} catch {
		// Use the system theme when storage is blocked before hydration.
	}
	var d = t === 'dark' || (t !== 'light' && matchMedia('(prefers-color-scheme: dark)').matches);
	document.documentElement.classList.add(d ? 'dark' : 'light');
})();
