-- Parent asked to remove FamilyGuard from a phone. The phone learns it on its next contact
-- (error DEVICE_UNINSTALL), switches its own protection off and opens Android's uninstall dialog.
ALTER TABLE devices ADD COLUMN uninstall_requested boolean NOT NULL DEFAULT false;
