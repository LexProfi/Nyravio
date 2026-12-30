-- SPDX-License-Identifier: Apache-2.0
-- Older clients recorded a conversation grant for both permanent and
-- temporary consent. The legacy rows do not attest which was chosen.
ALTER TABLE tool_trust_preferences ADD COLUMN IF NOT EXISTS session_reset BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE tool_trust_session_grants ADD COLUMN IF NOT EXISTS explicit_session BOOLEAN NOT NULL DEFAULT FALSE;
DELETE FROM tool_trust_session_grants WHERE explicit_session = FALSE;
UPDATE tool_trust_preferences SET trust_level = 'ASK', session_reset = TRUE
WHERE trust_level = 'SESSION';
