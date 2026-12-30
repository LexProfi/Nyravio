-- SPDX-License-Identifier: Apache-2.0
-- Wall time can repeat, including across deletion and re-creation.
ALTER TABLE admin_config ADD COLUMN revision VARCHAR(36);
UPDATE admin_config SET revision = CAST(gen_random_uuid() AS VARCHAR(36));
