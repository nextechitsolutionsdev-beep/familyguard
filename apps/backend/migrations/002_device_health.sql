-- Device health signals used to explain WHY a phone went silent (switched off, battery, unknown)
-- and per-child offline alert threshold.

ALTER TABLE children
  ADD COLUMN offline_alert_minutes int NOT NULL DEFAULT 30 CHECK (offline_alert_minutes BETWEEN 5 AND 1440);

ALTER TABLE devices
  ADD COLUMN battery_level int CHECK (battery_level IS NULL OR battery_level BETWEEN 0 AND 100),
  ADD COLUMN charging boolean,
  ADD COLUMN uninstall_protection boolean,
  ADD COLUMN last_shutdown_at timestamptz,
  ADD COLUMN last_boot_at timestamptz,
  ADD COLUMN offline_long_notified boolean NOT NULL DEFAULT false;
