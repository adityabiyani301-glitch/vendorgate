-- Businesses outside India have no PAN, GSTIN or IFSC. They have a tax number and a bank code of their own country.
alter table vendors
  alter column pan drop not null, alter column gstin drop not null, alter column state drop not null, alter column ifsc drop not null,
  add column country text, add column tax_number text, add column bank_code text;
alter table applicant_records
  alter column pan drop not null, alter column gstin drop not null, alter column state drop not null, alter column ifsc drop not null,
  add column country text, add column tax_number text, add column bank_code text;

create or replace view original_details as
  select 'vendors' as held_in, id, vendor_code, legal_name, trade_name, entity_type, pan, gstin, state, address,
         contact_name, email, phone, bank_name, account_holder, account_number, ifsc, source_case_id, country, tax_number, bank_code
  from vendors
  union all
  select 'applicant_records', id, record_code, legal_name, trade_name, entity_type, pan, gstin, state, address,
         contact_name, email, phone, bank_name, account_holder, account_number, ifsc, null::uuid, country, tax_number, bank_code
  from applicant_records;

-- A photo or Word file is turned into a PDF, which goes into "content". What was really sent is kept here.
alter table case_files add column original bytea, add column original_kind text;
