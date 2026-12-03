-- A child's own Google account: the child signs in with it on their phone to link it (instead of a QR code).
ALTER TABLE children ADD COLUMN google_email text;
CREATE UNIQUE INDEX children_google_email_unique ON children (lower(google_email))
  WHERE deleted_at IS NULL AND google_email IS NOT NULL;
