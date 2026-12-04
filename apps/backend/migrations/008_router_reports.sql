-- Which routers customers have (vendor/model/firmware only: never passwords, devices or addresses).
-- Lets the platform owner see demand and prioritise adding support for new routers.
CREATE TABLE router_reports (
  id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  family_id      uuid NOT NULL REFERENCES families(id) ON DELETE CASCADE,
  user_id        uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  vendor         text NOT NULL,
  model          text NOT NULL DEFAULT '',
  firmware       text NOT NULL DEFAULT '',
  page_title     text,
  server_header  text,
  adapter_id     text,
  supported      boolean NOT NULL DEFAULT false,
  times_opened   int NOT NULL DEFAULT 1,
  first_seen_at  timestamptz NOT NULL DEFAULT now(),
  last_seen_at   timestamptz NOT NULL DEFAULT now(),
  UNIQUE (family_id, vendor, model, firmware)
);
CREATE INDEX router_reports_model ON router_reports (vendor, model);
