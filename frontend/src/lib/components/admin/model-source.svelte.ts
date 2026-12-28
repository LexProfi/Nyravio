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

type Origin = 'Detected' | 'Custom' | 'Existing registration';
type Fields = Record<'displayName' | 'baseModelId' | 'contextWindow' | 'maxOutputTokens', string>;

export class ModelSource {
	private discoveredId = false;
	name = $state<Origin>('Detected');
	window = $state<Origin>('Custom');
	output = $state<Origin>('Custom');
	inherit = $state(false);
	review = $state(false);
	constructor(
		private readonly fields: Fields,
		readonly existing = false
	) {
		if (existing) this.name = this.window = this.output = 'Existing registration';
	}
	get ready() {
		return !!this.fields.contextWindow.trim() || this.inherit || this.existing;
	}
	invalidateDiscovery() {
		if (this.discoveredId) this.changeConnection();
	}
	changeConnection() {
		this.changeSource();
		if (this.discoveredId) this.fields.baseModelId = '';
		this.discoveredId = false;
	}
	editId() {
		this.discoveredId = false;
		this.changeSource();
	}
	private changeSource() {
		const d = this.fields;
		this.review = !!(d.baseModelId || d.contextWindow || d.maxOutputTokens || this.inherit);
		if (this.name === 'Detected') d.displayName = '';
		if (this.window === 'Detected') d.contextWindow = '';
		if (this.output === 'Detected') d.maxOutputTokens = '';
		this.inherit = false;
	}
	pick(id: string, label: string) {
		const d = this.fields;
		if (d.baseModelId !== id) this.changeSource();
		this.discoveredId = true;
		d.baseModelId = id;
		if (this.name === 'Detected' || !d.displayName.trim()) {
			this.name = 'Detected';
			d.displayName = label.trim() || id;
		}
	}
	setLimit(value: string, kind: 'context' | 'output' = 'context') {
		if (kind === 'output') {
			this.fields.maxOutputTokens = value;
			this.output = 'Detected';
		} else {
			this.fields.contextWindow = value;
			this.inherit = false;
			this.window = 'Detected';
		}
	}
}
