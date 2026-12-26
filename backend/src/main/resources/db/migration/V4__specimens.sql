-- The signature and company stamp we hold for each business, as small pictures. Forms are compared with them.
create table specimens (
  pan    text not null,
  kind   text not null,        -- SIGNATURE, STAMP
  image  bytea not null,       -- PNG
  primary key (pan, kind)
);
