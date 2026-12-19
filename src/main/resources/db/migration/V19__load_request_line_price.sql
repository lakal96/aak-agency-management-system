-- the selling price of one pack (from Connect Plus), so a load can be shown in rupees before it is saved
ALTER TABLE load_request_line ADD COLUMN price DECIMAL(12,2) NULL;
