-- The day a monthly payment was set up for. Without it a payment on the 31st moved to the 28th in February and stayed there.
ALTER TABLE scheduled_payments ADD COLUMN day_of_month INT;
-- Existing schedules may have moved already. The audit log kept the chosen start date ("... from 2026-08-31").
UPDATE scheduled_payments SET day_of_month = (
    SELECT MAX(CAST(SUBSTRING(a.details FROM CHAR_LENGTH(a.details) - 1 FOR 2) AS INT)) FROM audit_logs a
    WHERE a.action = 'SCHEDULE_CREATED' AND a.target = 'schedule:' || scheduled_payments.id
      AND a.details LIKE '% from ____-__-__');
UPDATE scheduled_payments SET day_of_month = EXTRACT(DAY FROM next_run_at AT TIME ZONE 'Asia/Kolkata') WHERE day_of_month IS NULL;
ALTER TABLE scheduled_payments ALTER COLUMN day_of_month SET NOT NULL;
ALTER TABLE scheduled_payments ADD CONSTRAINT chk_sched_day CHECK (day_of_month BETWEEN 1 AND 31);
