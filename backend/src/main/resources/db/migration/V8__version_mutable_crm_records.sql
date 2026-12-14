-- Protect stale forms for mutable records. Histories remain append-only.
ALTER TABLE leads ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK (version >= 0);
ALTER TABLE customers ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK (version >= 0);
ALTER TABLE persons ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK (version >= 0);
ALTER TABLE users ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK (version >= 0);
ALTER TABLE roles ADD COLUMN version bigint NOT NULL DEFAULT 0 CHECK (version >= 0);
