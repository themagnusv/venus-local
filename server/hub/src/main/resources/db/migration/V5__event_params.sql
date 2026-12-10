-- The values in each event's texts (JSON: name, soc, minutes), so a page can write them in its own language.
ALTER TABLE event ADD COLUMN params TEXT;
