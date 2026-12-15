-- Existing profiles start at version 0. Hibernate increments it on each entity update.
-- A reopened profile must reject requests captured before cancellation/reopening.
ALTER TABLE student_profiles
    ADD COLUMN version bigint NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_student_profiles_version CHECK (version >= 0);
