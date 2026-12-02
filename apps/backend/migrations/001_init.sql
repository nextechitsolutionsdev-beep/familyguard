-- FamilyGuard initial schema (MVP). All timestamps are UTC (timestamptz).
-- Every family-owned row is reachable through family_id for tenant isolation.

CREATE TABLE users (
  id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  email          text NOT NULL,
  password_hash  text NOT NULL,
  display_name   text NOT NULL,
  locale         text NOT NULL DEFAULT 'ar' CHECK (locale IN ('ar','en')),
  created_at     timestamptz NOT NULL DEFAULT now(),
  deleted_at     timestamptz
);
CREATE UNIQUE INDEX users_email_unique ON users (lower(email)) WHERE deleted_at IS NULL;

CREATE TABLE refresh_tokens (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash  text NOT NULL UNIQUE,
  expires_at  timestamptz NOT NULL,
  revoked_at  timestamptz,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX refresh_tokens_user ON refresh_tokens (user_id);

CREATE TABLE families (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  name        text NOT NULL,
  created_by  uuid NOT NULL REFERENCES users(id),
  created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE family_members (
  family_id   uuid NOT NULL REFERENCES families(id) ON DELETE CASCADE,
  user_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  role        text NOT NULL CHECK (role IN ('owner','guardian')),
  created_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (family_id, user_id)
);
CREATE INDEX family_members_user ON family_members (user_id);

CREATE TABLE children (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  family_id       uuid NOT NULL REFERENCES families(id) ON DELETE CASCADE,
  name            text NOT NULL,
  birth_year      int CHECK (birth_year BETWEEN 1990 AND 2100),
  timezone        text NOT NULL DEFAULT 'Africa/Cairo',
  avatar_color    text NOT NULL DEFAULT '#4f7cff',
  policy_version  bigint NOT NULL DEFAULT 1,
  created_at      timestamptz NOT NULL DEFAULT now(),
  deleted_at      timestamptz
);
CREATE INDEX children_family ON children (family_id) WHERE deleted_at IS NULL;

CREATE TABLE guardian_consents (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  family_id        uuid NOT NULL REFERENCES families(id) ON DELETE CASCADE,
  child_id         uuid NOT NULL REFERENCES children(id) ON DELETE CASCADE,
  user_id          uuid NOT NULL REFERENCES users(id),
  consent_version  text NOT NULL,
  accepted_at      timestamptz NOT NULL DEFAULT now()
);

-- Live controls per child (exactly one row per child).
CREATE TABLE child_controls (
  child_id               uuid PRIMARY KEY REFERENCES children(id) ON DELETE CASCADE,
  internet_paused        boolean NOT NULL DEFAULT false,
  internet_paused_until  timestamptz,
  device_paused          boolean NOT NULL DEFAULT false,
  device_paused_until    timestamptz,
  daily_quota_mb         int CHECK (daily_quota_mb IS NULL OR daily_quota_mb BETWEEN 1 AND 1048576),
  block_new_apps         boolean NOT NULL DEFAULT false,
  updated_at             timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE pairing_codes (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  child_id    uuid NOT NULL REFERENCES children(id) ON DELETE CASCADE,
  code_hash   text NOT NULL UNIQUE,
  expires_at  timestamptz NOT NULL,
  used_at     timestamptz,
  created_by  uuid NOT NULL REFERENCES users(id),
  created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE devices (
  id                           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  child_id                     uuid NOT NULL REFERENCES children(id) ON DELETE CASCADE,
  platform                     text NOT NULL DEFAULT 'android' CHECK (platform IN ('android','ios')),
  model                        text,
  manufacturer                 text,
  os_version                   text,
  sdk_int                      int,
  app_version                  text,
  mode                         text NOT NULL DEFAULT 'standard' CHECK (mode IN ('standard','protected')),
  status                       text NOT NULL DEFAULT 'active' CHECK (status IN ('active','retired')),
  secret_hash                  text NOT NULL,
  capabilities                 jsonb NOT NULL DEFAULT '[]',
  permission_state             jsonb NOT NULL DEFAULT '{}',
  vpn_active                   boolean,
  last_seen_at                 timestamptz,
  offline_notified             boolean NOT NULL DEFAULT false,
  last_policy_version_applied  bigint,
  enrolled_at                  timestamptz NOT NULL DEFAULT now(),
  retired_at                   timestamptz
);
CREATE INDEX devices_child ON devices (child_id) WHERE status = 'active';

-- App identity is (platform, app_ref): Android package name today, iOS token later.
CREATE TABLE device_apps (
  device_id      uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  app_ref        text NOT NULL,
  label          text NOT NULL,
  is_system      boolean NOT NULL DEFAULT false,
  first_seen_at  timestamptz NOT NULL DEFAULT now(),
  updated_at     timestamptz NOT NULL DEFAULT now(),
  removed_at     timestamptz,
  PRIMARY KEY (device_id, app_ref)
);

CREATE TABLE app_rules (
  id                   uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  child_id             uuid NOT NULL REFERENCES children(id) ON DELETE CASCADE,
  platform             text NOT NULL DEFAULT 'android',
  app_ref              text NOT NULL,
  action               text NOT NULL CHECK (action IN ('block','limit','always_allow')),
  daily_limit_minutes  int CHECK (daily_limit_minutes IS NULL OR daily_limit_minutes BETWEEN 1 AND 1440),
  created_at           timestamptz NOT NULL DEFAULT now(),
  updated_at           timestamptz NOT NULL DEFAULT now(),
  UNIQUE (child_id, platform, app_ref),
  CHECK (action <> 'limit' OR daily_limit_minutes IS NOT NULL)
);

CREATE TABLE usage_daily (
  device_id           uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  local_date          date NOT NULL,
  app_ref             text NOT NULL,
  foreground_seconds  int NOT NULL DEFAULT 0,
  launches            int NOT NULL DEFAULT 0,
  blocked_attempts    int NOT NULL DEFAULT 0,
  updated_at          timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (device_id, local_date, app_ref)
);

CREATE TABLE data_usage_daily (
  device_id   uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  local_date  date NOT NULL,
  app_ref     text NOT NULL,
  network     text NOT NULL CHECK (network IN ('wifi','mobile')),
  rx_bytes    bigint NOT NULL DEFAULT 0,
  tx_bytes    bigint NOT NULL DEFAULT 0,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (device_id, local_date, app_ref, network)
);

CREATE TABLE device_events (
  id           bigserial PRIMARY KEY,
  device_id    uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  type         text NOT NULL,
  payload      jsonb NOT NULL DEFAULT '{}',
  occurred_at  timestamptz NOT NULL,
  received_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX device_events_device ON device_events (device_id, occurred_at DESC);

CREATE TABLE notifications (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  family_id   uuid NOT NULL REFERENCES families(id) ON DELETE CASCADE,
  child_id    uuid REFERENCES children(id) ON DELETE CASCADE,
  device_id   uuid REFERENCES devices(id) ON DELETE CASCADE,
  type        text NOT NULL,
  payload     jsonb NOT NULL DEFAULT '{}',
  read_at     timestamptz,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX notifications_family ON notifications (family_id, created_at DESC);

CREATE TABLE audit_log (
  id           bigserial PRIMARY KEY,
  family_id    uuid,
  actor_type   text NOT NULL CHECK (actor_type IN ('user','device','system')),
  actor_id     text,
  action       text NOT NULL,
  target_type  text,
  target_id    text,
  metadata     jsonb NOT NULL DEFAULT '{}',
  created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_log_family ON audit_log (family_id, created_at DESC);
