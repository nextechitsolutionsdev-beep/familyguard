-- Shape of a router's admin pages after the parent signed in (page paths, form addresses, field names
-- and types; never values), so adapters can be finished for firmwares whose page names we do not know.
ALTER TABLE router_reports ADD COLUMN admin_map jsonb;
