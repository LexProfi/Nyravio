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

export type ShortcutContext = 'global' | 'chat' | 'sidebar' | 'canvas';

export type ModifierKey = 'primary' | 'shift' | 'alt';

export interface KeyCombo {
	readonly key: string;
	readonly modifiers: readonly ModifierKey[];
}

export interface ShortcutDefinition {
	readonly id: string;
	readonly label: string;
	readonly context: ShortcutContext;
	readonly defaultBinding: KeyCombo;
	readonly rebindable: boolean;
}
