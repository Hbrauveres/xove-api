-- Who speaks in a room, its owner's choice (workspace #468). The default is for the rooms there are, and for
-- those the previous code makes, which never names this column.
alter table rooms add column voice varchar(16) not null default 'EVERYONE'
    check (voice in ('EVERYONE', 'STREAMS', 'NOBODY'));
