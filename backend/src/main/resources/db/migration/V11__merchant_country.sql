-- Where a merchant is based (ISO 3166 code), so a card with "International use" off can be declined abroad.
ALTER TABLE accounts ADD COLUMN merchant_country VARCHAR(2);
UPDATE accounts SET merchant_country = 'IN' WHERE merchant_category IS NOT NULL;
ALTER TABLE accounts ADD CONSTRAINT chk_merchant_country CHECK (merchant_category IS NULL OR merchant_country IS NOT NULL);
