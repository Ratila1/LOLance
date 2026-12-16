ALTER TABLE instruments
    ADD COLUMN IF NOT EXISTS initial_price_minor BIGINT;

UPDATE instruments
SET initial_price_minor = last_price_minor
WHERE initial_price_minor IS NULL;

ALTER TABLE instruments
    ALTER COLUMN initial_price_minor SET NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'chk_instruments_initial_price_positive'
    ) THEN
        ALTER TABLE instruments
            ADD CONSTRAINT chk_instruments_initial_price_positive
            CHECK (initial_price_minor > 0);
    END IF;
END $$;
