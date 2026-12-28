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

-- Legacy totals retain their known values without asserting complete coverage.
ALTER TABLE agent_tasks ADD COLUMN usage_calls INTEGER NOT NULL DEFAULT 0;
ALTER TABLE agent_tasks ADD COLUMN input_reports INTEGER NOT NULL DEFAULT 0;
ALTER TABLE agent_tasks ADD COLUMN output_reports INTEGER NOT NULL DEFAULT 0;
UPDATE agent_tasks SET usage_calls = 1 WHERE total_input_tokens > 0 OR total_output_tokens > 0;
