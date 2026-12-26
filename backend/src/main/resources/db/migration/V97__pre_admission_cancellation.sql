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

-- Stop may arrive before the transaction creating the first conversation.
-- Only terminal, inactive cancellation records can exist without a thread.
ALTER TABLE chat_turn_requests ALTER COLUMN thread_id DROP NOT NULL;
ALTER TABLE chat_turn_requests ADD CONSTRAINT chk_turn_admission
    CHECK (thread_id IS NOT NULL OR (status = 'FAILED' AND active_thread_key IS NULL));
