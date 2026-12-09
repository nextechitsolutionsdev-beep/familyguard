-- Silent router report, extended so adapters can be written for models we do not support yet:
-- the router's home-network address (e.g. 192.168.1.1), its login page path, and the SHAPE of its
-- login page (form addresses, field names and types; never any value, password or user name).
ALTER TABLE router_reports
  ADD COLUMN gateway    text,
  ADD COLUMN login_path text,
  ADD COLUMN page_map   jsonb;
