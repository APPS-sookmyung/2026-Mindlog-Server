-- Google login creates an onboarding account before profile details are collected.
ALTER TABLE users ALTER COLUMN gender DROP NOT NULL;
ALTER TABLE users ALTER COLUMN birth_year DROP NOT NULL;
