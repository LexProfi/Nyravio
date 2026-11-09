/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */

-- Defensive database invariant: application-level row locks are not enough
-- if another code path bypasses the managed reservation service.
-- Failed and completed requests remain in the idempotency journal.
CREATE UNIQUE INDEX uq_chat_turn_requests_single_in_progress
    ON chat_turn_requests(thread_id)
    WHERE status = 'IN_PROGRESS';
