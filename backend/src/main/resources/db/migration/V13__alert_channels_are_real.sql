-- alerts.channels used to list email and SMS by severity although nothing was sent. From now on EMAIL is added only
-- after a message has left, and SMS is gone, so the old labels are cleared.
UPDATE alerts SET channels = 'IN_APP';
