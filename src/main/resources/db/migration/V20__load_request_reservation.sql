-- the daily stock reservation is a request too (source 'reservation'), so the source column needs a little more room
ALTER TABLE load_request MODIFY source VARCHAR(20) NOT NULL;
