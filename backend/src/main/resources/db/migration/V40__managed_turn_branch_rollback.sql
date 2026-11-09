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

-- Persist inverse branch operations so cancellation, provider failure or
-- abandoned-request recovery can restore the previously active transcript.
ALTER TABLE chat_turn_requests
    ADD COLUMN replaced_message_ids TEXT;

ALTER TABLE chat_turn_requests
    ADD COLUMN replacement_user_message_id VARCHAR(255);
