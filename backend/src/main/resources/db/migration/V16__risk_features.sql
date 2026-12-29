-- What the fraud model was asked about a payment. With the analyst's later answer it becomes a training example.
ALTER TABLE risk_assessments ADD COLUMN features VARCHAR(1000);
