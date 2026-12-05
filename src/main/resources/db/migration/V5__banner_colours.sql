-- The banner's colours, kept beside its picture (workspace spec 0291), and which of the two shows.
-- Both may be empty; the previous code never reads them, so it still runs on this schema.

-- The colours as the editor saves them: the type, and each colour's colour, strength and place,
-- as JSON. The API checks them before they get here.
alter table users add column banner_colours text;

-- What the banner shows: 'image' (the kept picture), 'colours', or null (the picture if there is
-- one, otherwise the banner generated from the person's code).
alter table users add column banner_shows varchar(7) check (banner_shows in ('image', 'colours'));
