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

import { submitApprovalDecision, approvalStatus } from './approvalApi.ts';
import type { ApprovalRequest, ApprovalDecisionType, TrustLevel } from './types.ts';
export async function confirmDecision(
	approval: ApprovalRequest,
	decision: ApprovalDecisionType,
	trust?: TrustLevel
) {
	try {
		await submitApprovalDecision(approval.approvalId, decision, trust);
		return 'accepted';
	} catch {
		const status = await approvalStatus(approval.approvalId).catch(() => null);
		if (status && ['APPROVED', 'REJECTED', 'EXPIRED', 'CANCELLED'].includes(status.state))
			return 'resolved';
		return 'unknown';
	}
}
