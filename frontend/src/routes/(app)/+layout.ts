// Copyright 2026 Aleksandr Listopad
// SPDX-License-Identifier: Apache-2.0

import { requireAuth } from '#lib/auth/guard.ts';
import type { LayoutLoad } from './$types';

export const load: LayoutLoad = ({ url }) => {
	requireAuth(url);
};
