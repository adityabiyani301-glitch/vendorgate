-- Pauses briefly before each stage so that people can follow a live demo.
alter table cases add column step_mode boolean not null default false;
