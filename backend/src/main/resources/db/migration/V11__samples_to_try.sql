-- A sample on the upload page starts from the same state every time: the vendor that an earlier run of the same sample
-- added to our records is taken out first. What was changed on that vendor stays in the history, and the audit trail is
-- never touched.
alter table vendor_history alter column vendor_id drop not null;
alter table vendor_history drop constraint vendor_history_vendor_id_fkey;
alter table vendor_history add constraint vendor_history_vendor_id_fkey foreign key (vendor_id) references vendors(id) on delete set null;

-- Which sample a file belongs to, when several samples are uploaded together.
alter table upload_files add column sample text;

-- What the vendors of one upload are compared by, before any of them is in our records.
alter table cases add column pay_account text;
alter table cases add column pay_bank text;
alter table cases add column business text;
