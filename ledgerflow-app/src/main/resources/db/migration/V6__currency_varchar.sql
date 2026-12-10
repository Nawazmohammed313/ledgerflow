-- LedgerFlow V6 -- align currency columns with JPA varchar(3) mapping.
ALTER TABLE plans ALTER COLUMN currency TYPE VARCHAR(3);
ALTER TABLE invoices ALTER COLUMN currency TYPE VARCHAR(3);
ALTER TABLE bank_transactions ALTER COLUMN currency TYPE VARCHAR(3);
