-- The public demo runs on a free server that is asleep most nights, so the daily reset cannot rely on memory
-- or on the server being awake at 03:00. Both things it needs are kept here instead.

-- When the demo data was last wiped. A database that already holds users has never been reset, so it counts as overdue.
CREATE TABLE demo_state (
    id            INT PRIMARY KEY,
    last_reset_at TIMESTAMP WITH TIME ZONE NOT NULL
);
INSERT INTO demo_state (id, last_reset_at)
SELECT 1, CASE WHEN EXISTS (SELECT 1 FROM users) THEN TIMESTAMP WITH TIME ZONE '2000-01-01 00:00:00+00' ELSE CURRENT_TIMESTAMP END;

-- The settings a reset puts back after visitors have edited the rules.
-- A later migration that adds a rule or changes a default must set these columns too.
ALTER TABLE fraud_rules ADD COLUMN default_points INT;
ALTER TABLE fraud_rules ADD COLUMN default_threshold NUMERIC(19, 2);
ALTER TABLE fraud_rules ADD COLUMN default_enabled BOOLEAN;
UPDATE fraud_rules SET default_points = points, default_threshold = threshold, default_enabled = enabled;
