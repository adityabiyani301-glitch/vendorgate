-- The original details we hold for businesses that are not onboarded yet. A submission is compared with these.
-- Vendors we already work with are in "vendors". The view below shows both together.
create table applicant_records (
  id              bigserial primary key,
  record_code     text not null unique,
  legal_name      text not null,
  trade_name      text,
  entity_type     text not null,
  pan             text not null unique,
  gstin           text not null,
  state           text not null,
  address         text,
  contact_name    text,
  email           text,
  phone           text,
  bank_name       text,
  account_holder  text,
  account_number  text not null,
  ifsc            text not null,
  added_at        timestamptz not null default now()
);
create index applicant_records_gstin on applicant_records (gstin);
create index applicant_records_account on applicant_records (account_number, ifsc);

create view original_details as
  select 'vendors' as held_in, id, vendor_code, legal_name, trade_name, entity_type, pan, gstin, state, address,
         contact_name, email, phone, bank_name, account_holder, account_number, ifsc, source_case_id
  from vendors
  union all
  select 'applicant_records', id, record_code, legal_name, trade_name, entity_type, pan, gstin, state, address,
         contact_name, email, phone, bank_name, account_holder, account_number, ifsc, null::uuid
  from applicant_records;

-- When the vendor last opened the link in their email. Reminders wait after that.
alter table cases add column vendor_seen_at timestamptz;
