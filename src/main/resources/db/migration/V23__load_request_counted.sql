-- an unload request carries the packs a person counted on the lorry (the unload is only saved when this equals Connect Plus's own total)
ALTER TABLE load_request ADD COLUMN counted_total INT NULL;
