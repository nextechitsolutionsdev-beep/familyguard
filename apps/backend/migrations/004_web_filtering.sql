-- Website filtering (enforced on the phone by a DNS filter inside the local VPN).

ALTER TABLE child_controls
  ADD COLUMN web_adult_filter boolean NOT NULL DEFAULT false,  -- adult + malicious sites (family DNS resolver)
  ADD COLUMN web_safe_search boolean NOT NULL DEFAULT false;   -- Google / YouTube / Bing safe modes

-- Parent's own lists. A domain also covers its subdomains (example.com -> www.example.com).
CREATE TABLE web_rules (
  child_id    uuid NOT NULL REFERENCES children(id) ON DELETE CASCADE,
  domain      text NOT NULL CHECK (domain ~ '^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$' AND length(domain) <= 253),
  action      text NOT NULL CHECK (action IN ('block', 'allow')),
  created_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (child_id, domain)
);

-- Blocked website attempts per day (only blocked domains are recorded, never normal browsing).
CREATE TABLE web_block_daily (
  device_id   uuid NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  local_date  date NOT NULL,
  domain      text NOT NULL,
  count       int NOT NULL DEFAULT 0,
  updated_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (device_id, local_date, domain)
);
