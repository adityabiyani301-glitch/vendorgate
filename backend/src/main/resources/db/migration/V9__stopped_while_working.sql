-- How often the server stopped while it worked on this. A file that brings the server down would do so after every start,
-- so after a few times it is left to a person.
alter table runs add column interrupted int not null default 0;
alter table upload_files add column tries int not null default 0;

-- When the connection breaks off, the website sends the same part of an upload once more. Each file of it is kept once.
delete from upload_files a using upload_files b
where a.upload_id = b.upload_id and a.sha256 = b.sha256 and a.file_name = b.file_name
  and coalesce(a.folder, '') = coalesce(b.folder, '') and a.position > b.position;
create unique index upload_files_once on upload_files (upload_id, sha256, md5(coalesce(folder, '') || '/' || file_name));

-- Files that took far too long or filled the memory. After two times they are not opened again, not even after a restart.
create table heavy_files (
    sha256   text primary key,
    times    int not null,
    found_at timestamptz not null default now()
);
