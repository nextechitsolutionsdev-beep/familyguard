-- Free trial and subscriptions.
-- Every family gets a 30-day free trial. A phone gets only one trial: if the same phone (by a hash of its
-- Android ID, never the raw value) is linked to a new account, that family's trial ends 30 days after the
-- phone's first trial started. Paid time is stored in subscribed_until (set manually by the platform
-- owner for now; Google Play billing later).
ALTER TABLE families ADD COLUMN trial_ends_at timestamptz;
-- Existing families (before launch) start their trial today.
UPDATE families SET trial_ends_at = greatest(created_at, now()) + interval '30 days';
ALTER TABLE families ALTER COLUMN trial_ends_at SET NOT NULL;
ALTER TABLE families ALTER COLUMN trial_ends_at SET DEFAULT now() + interval '30 days';
ALTER TABLE families ADD COLUMN subscribed_until timestamptz;

CREATE TABLE device_trials (
  hw_hash          text PRIMARY KEY,
  first_seen_at    timestamptz NOT NULL DEFAULT now(),
  first_family_id  uuid REFERENCES families(id) ON DELETE SET NULL
);
ALTER TABLE devices ADD COLUMN hw_hash text;

-- Platform settings edited from the admin site (e.g. the subscription price).
CREATE TABLE app_settings (
  key         text PRIMARY KEY,
  value       jsonb NOT NULL,
  updated_at  timestamptz NOT NULL DEFAULT now()
);
