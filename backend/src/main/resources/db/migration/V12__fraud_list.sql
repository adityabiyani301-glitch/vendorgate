-- Businesses that cheated somebody or did not pay what they owed. Every submission is compared with all of them.
-- Only the name is needed to put one on the list: insert into fraud_vendors (legal_name, reason) values ('…', '…');
create sequence fraud_code_seq;
create table fraud_vendors (
  id              bigint generated always as identity primary key,
  fraud_code      text not null unique default 'F-' || lpad(nextval('fraud_code_seq')::text, 4, '0'),
  kind            text not null default 'FRAUD' check (kind in ('FRAUD', 'DEFAULTER')),
  reason          text,
  legal_name      text not null,
  trade_name      text,
  entity_type     text,
  pan             text,
  gstin           text,
  state           text,
  address         text,
  contact_name    text,
  email           text,
  phone           text,
  bank_name       text,
  account_holder  text,
  account_number  text,
  ifsc            text,
  country         text,                -- empty for India
  tax_number      text,                -- outside India
  bank_code       text,                -- outside India
  signature       bytea,               -- a picture of it, if there is one
  listed_on       date not null default current_date
);
alter sequence fraud_code_seq owned by fraud_vendors.fraud_code;

-- What the newest run found. LISTED: it is one of them. SIMILAR: a person has to compare the two. CLEARED: a person did, and it is somebody else.
alter table cases add column fraud text;
alter table cases add column fraud_code text;
create index cases_fraud on cases (fraud_code) where fraud_code is not null;

-- A run that was not finished when this version came gets the new step as well.
update run_stages set idx = idx + 100 where idx >= 5 and run_id in (select id from runs where status in ('QUEUED', 'RUNNING'));
insert into run_stages (run_id, idx, code, title, status)
  select id, 5, 'FRAUD', 'Compare with the fraud list', 'WAITING' from runs where status in ('QUEUED', 'RUNNING');
update run_stages set idx = idx - 99 where idx >= 100;
