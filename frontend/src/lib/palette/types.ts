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

export type PaletteMode = 'search' | 'command' | 'navigation';

export type CommandCategory = 'general' | 'navigation' | 'appearance' | 'model' | 'chat';

export interface PaletteCommand {
	readonly id: string;
	readonly label: string;
	readonly category: CommandCategory;
	readonly keywords?: readonly string[];
	readonly icon?: string;
	readonly execute: () => void;
}

export interface NavigationDestination {
	readonly id: string;
	readonly label: string;
	readonly path: string;
	readonly group: 'page' | 'conversation';
}

export interface SearchResult {
	readonly id: string;
	readonly title: string;
	readonly threadId: string;
	readonly updatedAt: string;
}

export interface RecentEntry {
	readonly type: 'command' | 'navigation' | 'search';
	readonly id: string;
	readonly label: string;
	readonly timestamp: number;
}

export interface FuzzyMatch {
	readonly score: number;
	readonly indices: readonly number[];
}

export interface PaletteItem {
	readonly id: string;
	readonly label: string;
	readonly type: 'command' | 'navigation' | 'search' | 'recent';
	readonly category?: string;
	readonly meta?: string;
	readonly action: () => void;
}
