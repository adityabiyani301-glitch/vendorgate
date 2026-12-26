-- Every email also goes to one real inbox of your own. The copy is sent after the decision, one at a time, and tried
-- again later when the email service refuses it, for example because the free plan has a limit per day.
alter table emails
  add column copy_status  text,          -- WAITING, SENT, FAILED, or null when no copy was wanted
  add column copy_to      text,
  add column copy_sent_at timestamptz,
  add column copy_tries   int not null default 0,
  add column copy_next    timestamptz,   -- when a waiting copy is tried
  add column copy_problem text;          -- what went wrong the last time
update emails set copy_status = 'SENT', copy_sent_at = created_at, copy_to = substring(detail from 'sent to (\S+@\S+)$') where status = 'SENT';
create index emails_copy_waiting on emails (copy_next) where copy_status = 'WAITING';
create index emails_newest on emails (created_at desc);

-- Abroad the legal form is part of the name, so it is not asked for and may be empty.
alter table vendors alter column entity_type drop not null;
alter table applicant_records alter column entity_type drop not null;
