-- One row per timed job, used by ShedLock: with several servers on one database, only the holder of the row runs the job.
CREATE TABLE shedlock (
    name        VARCHAR(64) PRIMARY KEY,
    lock_until  TIMESTAMP(3) NOT NULL,
    locked_at   TIMESTAMP(3) NOT NULL,
    locked_by   VARCHAR(255) NOT NULL,
    last_run_at TIMESTAMP WITH TIME ZONE -- ours, for the admin health page
);
