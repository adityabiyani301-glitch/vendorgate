-- The files of a folder or a bulk upload wait here until the app has read them and knows which ones belong together.
create table uploads (
  id          uuid primary key,                    -- the batch_id of the cases that come out of it
  status      text not null default 'RECEIVING',   -- RECEIVING, SORTING, DONE, FAILED
  deep_read   boolean not null default false,
  files       int not null default 0,              -- how many there were, filled in at the end
  created_at  timestamptz not null default now()
);
create table upload_files (
  id            uuid primary key,
  upload_id     uuid not null references uploads(id) on delete cascade,
  position      bigserial,
  folder        text,                              -- inside the chosen folder, or null for files chosen one by one
  file_name     text not null,
  sha256        text not null,
  size_bytes    int not null,
  pages         int not null,
  content       bytea not null,
  original      bytea,
  original_kind text,
  seen          boolean not null default false,
  read_result   jsonb
);
create index upload_files_upload on upload_files (upload_id, position);
