ALTER TABLE ping_logs ADD COLUMN in_maintenance BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE monitors ADD COLUMN maintenance_from TIMESTAMP WITH TIME ZONE;
ALTER TABLE monitors ADD COLUMN heartbeat_token VARCHAR(64);
ALTER TABLE monitors ADD COLUMN last_heartbeat_at TIMESTAMP WITH TIME ZONE;
CREATE UNIQUE INDEX ux_monitors_heartbeat_token ON monitors (heartbeat_token);
ALTER TABLE incidents ADD COLUMN acknowledged_at TIMESTAMP WITH TIME ZONE;
