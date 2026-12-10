-- Per-tenant database configuration for infrastructure-level isolation.
-- In single-tenant mode these columns remain NULL — all data lives in the
-- primary database and no routing occurs.
-- In multi-tenant mode a non-NULL db_url enables a dedicated connection pool
-- routed via AbstractRoutingDataSource.  db_password_ref uses the secret
-- resolution service (env:, file:, plain: schemes).

ALTER TABLE tenants ADD COLUMN db_url         VARCHAR(1024);
ALTER TABLE tenants ADD COLUMN db_username     VARCHAR(255);
ALTER TABLE tenants ADD COLUMN db_password_ref VARCHAR(1024);
