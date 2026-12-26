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
import { authService } from './auth/service.svelte.ts';

/** A list owned by a single view or session. Drafts must never mutate these rows. */
export class Catalog<T> {
	items = $state.raw<T[]>([]);
	loading = $state(false);
	loaded = $state(false);
	error = $state('');
	private revision = 0;
	private pending?: Promise<void>;
	private epoch = 0;

	constructor(
		private read: (current: () => boolean) => Promise<T[]>,
		private onLoaded?: (items: T[]) => void
	) {}

	ensure() {
		if (!this.loaded) return this.load();
	}

	// Concurrent readers join the same request. Only invalidation requests a newer snapshot.
	load(): Promise<void> {
		if (this.pending) return this.pending;
		const guard = authService.createSessionGuard();
		this.loading = true;
		this.error = '';
		const epoch = this.epoch;
		const run = async () => {
			try {
				while (guard.isValid() && this.epoch === epoch) {
					const version = this.revision;
					const current = () => guard.isValid() && version === this.revision;
					try {
						const rows = await this.read(current);
						if (current()) {
							this.items = rows;
							this.loaded = true;
							this.error = '';
							this.onLoaded?.(rows);
						}
					} catch (err) {
						if (current())
							this.error = err instanceof Error ? err.message : 'Unable to load catalog';
					}
					if (version === this.revision) break;
				}
			} finally {
				if (this.epoch === epoch) {
					this.pending = undefined;
					this.loading = false;
				}
			}
		};
		// Install ownership before the reader can throw or invalidate the snapshot.
		this.pending = Promise.resolve().then(run);
		return this.pending;
	}

	refresh() {
		this.revision++;
		return this.load();
	}

	update(change: (items: T[]) => T[]) {
		this.revision++;
		this.items = change(this.items);
	}

	reset() {
		this.epoch++;
		this.revision++;
		this.pending = undefined;
		this.items = [];
		this.loaded = false;
		this.loading = false;
		this.error = '';
	}
}
