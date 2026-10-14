-- Account lockout fields for brute-force protection (spec §3.22)
ALTER TABLE users ADD COLUMN failed_login_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE users ADD COLUMN locked_until TIMESTAMP WITH TIME ZONE;
ALTER TABLE users ADD COLUMN lockout_level INT NOT NULL DEFAULT 0;
