-- App icons (content-addressed: the key is the SHA-256 of the PNG, so identical icons are stored once)
-- and an app "kind" decided on the phone:
--   essential = phone/settings/home screen/FamilyGuard (never shown in the controls list)
--   important = user-installed apps and media/social/game/browser apps (shown first)
--   system    = other preinstalled tools (clock, calculator, files...) shown in a collapsed section

CREATE TABLE app_icons (
  hash        text PRIMARY KEY CHECK (hash ~ '^[0-9a-f]{64}$'),
  png         bytea NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE device_apps
  ADD COLUMN kind text NOT NULL DEFAULT 'important' CHECK (kind IN ('essential', 'important', 'system')),
  ADD COLUMN icon_hash text;
