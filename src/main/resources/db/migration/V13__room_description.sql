-- What a room is for, in its owner's words (workspace #454). Null: nothing is said, as in the rooms there are
-- and in those the previous code makes. 1 to 80 characters as people see them, each up to 4 code points.
alter table rooms add column description varchar(320);
