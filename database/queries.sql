-- Queries for DBeaver. Connect to PostgreSQL, host localhost, port 5433, database postgres, user postgres, no password.
-- The app must be running. Click inside one query and press Ctrl+Enter to run it.
-- If you do not see the tables, open: postgres > Schemas > public > Tables.

-- 1. How much is in the database?
select (select count(*) from vendors)           as vendors_we_work_with,
       (select count(*) from applicant_records) as original_details_of_new_businesses,
       (select count(*) from tax_registry)      as tax_registry,
       (select count(*) from bank_registry)     as bank_registry,
       (select count(*) from tax_registry_abroad)  as tax_registers_of_other_countries,
       (select count(*) from bank_registry_abroad) as banks_of_other_countries,
       (select count(*) from blocklist)         as blocklist,
       (select count(*) from fraud_vendors)     as fraud_list,
       (select count(*) from cases)             as submissions,
       (select count(*) from emails)            as emails;

-- 2. The original details of every business. This is what the "Fetch original details" button reads.
select * from original_details order by held_in, vendor_code;

-- 3. The original details of one business.
select * from original_details where legal_name ilike '%nilgiri%';

-- 3b. Businesses from other countries, and what their own tax offices and banks say about them.
select o.held_in, o.vendor_code, o.legal_name, o.country, o.tax_number, t.legal_name as tax_office_name, t.status as tax_status,
       o.account_number, b.holder_name as bank_says_account_belongs_to
from original_details o
left join tax_registry_abroad t on t.country = o.country and t.tax_number = o.tax_number
left join bank_registry_abroad b on b.account_number = o.account_number
where o.country is not null and o.country <> 'India' order by o.country, o.legal_name;

-- 4. The newest submissions and what was decided.
select ref, vendor_name, status, owner as waiting_for, summary, created_at from cases order by created_at desc;

-- 5. What was read from the newest uploaded form.
select c.ref, f.key as field, f.value as on_the_form
from cases c
join lateral (select read_result from runs where case_id = c.id and read_result is not null order by queued_at desc limit 1) r on true
cross join lateral jsonb_array_elements(r.read_result -> 'docs') d
cross join lateral jsonb_each_text(d -> 'fields') f
where d ->> 'type' = 'REGISTRATION_FORM'
  and c.id = (select id from cases order by created_at desc limit 1);

-- 6. All emails, newest first. to_address is the vendor, copy_to is your own inbox.
--    copy_status: SENT = in your inbox, WAITING = follows by itself, FAILED = could not be sent, empty = no copy was asked for.
select c.ref, c.vendor_name, case when c.batch_id is null then 'one vendor' else 'bulk upload' end as upload, e.kind, e.to_address, e.subject,
       e.created_at, e.copy_status, e.copy_to, e.copy_sent_at, e.copy_problem
from emails e join cases c on c.id = e.case_id order by e.created_at desc;

-- 6b. How many emails there are, and how many copies reached your inbox.
select count(*) as emails, count(*) filter (where copy_status = 'SENT') as in_your_inbox, count(*) filter (where copy_status = 'WAITING') as waiting,
       count(*) filter (where copy_status = 'FAILED') as not_sent, count(*) filter (where copy_status is null) as no_copy_asked_for from emails;

-- 7. PROVE THE CONNECTION: change an original value, then press "Fetch again" on that vendor's case.
--    The phone box is highlighted straight away. Press "Run again" and the decision changes too.
-- update applicant_records set phone = '+91 00000 12345' where legal_name ilike '%nilgiri%';
--    Put it back:
-- update applicant_records set phone = '+91 00000 00001' where legal_name ilike '%nilgiri%';

-- 8. TEST REMINDERS WITHOUT WAITING: pretend 4 hours have passed for one case. Use your own case number.
--    Within about 40 seconds the reminder is in Mailboxes. Run it again for the next reminder.
-- update emails set created_at = created_at - interval '4 hours' where case_id = (select id from cases where ref = 'VO-2026-0001');
-- update cases set vendor_seen_at = vendor_seen_at - interval '4 hours' where ref = 'VO-2026-0001';

-- 9. ADD YOUR OWN MADE-UP BUSINESS. All three inserts are needed: our record, the tax registry and the bank.
--    Change the values, remove the dashes in front, select all three and press Alt+X.
--    Use an email ending in .example so the mail lands in Mailboxes. "Reset demo data" removes rows you add.
-- insert into applicant_records (record_code, legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name,
--                                email, phone, bank_name, account_holder, account_number, ifsc)
-- values ('MY-0001', 'My Demo Company Private Limited', null, 'Private Limited', 'XXXCM0001A', '33XXXCM0001A1Z7', 'Tamil Nadu',
--         '1 Demo Street, Chennai', 'Demo Person', 'accounts@mydemo.example', '+91 00000 11111', 'Sample Demo Bank',
--         'My Demo Company Private Limited', '900099990001', 'SDBK0001234');
-- insert into tax_registry (gstin, pan, legal_name, trade_name, state, status)
-- select gstin, pan, legal_name, trade_name, state, 'ACTIVE' from applicant_records where record_code = 'MY-0001';
-- insert into bank_registry (ifsc, account_number, holder_name, bank_name)
-- select ifsc, account_number, account_holder, bank_name from applicant_records where record_code = 'MY-0001';

-- 10. The signature and stamp we hold for one business. Double-click a value in the image column to see the picture.
select distinct d.legal_name, s.kind, s.image from specimens s join original_details d on d.pan = s.pan
where d.legal_name ilike '%aarkova consulting%' order by s.kind;

-- 11. THE FRAUD LIST: vendors who cheated somebody or did not pay. The page "Fraud list" of the website shows the same.
select fraud_code, kind, legal_name, trade_name, reason, listed_on, pan, gstin, contact_name, address, phone, email, bank_name, account_holder, account_number, ifsc,
       coalesce(country, 'India') as country, tax_number, bank_code, signature
from fraud_vendors order by fraud_code;

-- 12. The submissions that are like somebody on the fraud list, newest first.
--     LISTED = the same PAN, tax number or bank account. SIMILAR = something else is the same or nearly the same.
--     CLEARED = a person has compared the two and approved the vendor, because it is somebody else.
select c.ref, c.vendor_name, c.fraud, c.fraud_code, f.legal_name as on_the_fraud_list, f.kind, c.status, c.owner as waiting_for, c.decided_by, c.created_at
from cases c left join fraud_vendors f on f.fraud_code = c.fraud_code where c.fraud is not null order by c.created_at desc;

-- 13. PUT SOMEBODY ON THE FRAUD LIST. Only the name is needed, but every other detail helps to find them again.
--     It counts from the next submission on. For a case that is still open, press "Run again" on its page.
-- insert into fraud_vendors (kind, reason, legal_name, pan, contact_name, address, phone, email, account_number, ifsc)
-- values ('FRAUD', 'Took the money and never delivered', 'My Demo Fraud Traders', 'XXXCF0001A', 'Demo Person', '1 Demo Street, Chennai',
--         '+91 00000 22222', 'accounts@mydemofraud.example', '900099990002', 'SDBK0001234');

-- 14. PUT A BUSINESS FROM OUR RECORDS ON THE FRAUD LIST, with all its details and its signature. FRAUD or DEFAULTER.
-- insert into fraud_vendors (kind, reason, legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name, email, phone,
--                            bank_name, account_holder, account_number, ifsc, country, tax_number, bank_code, signature)
-- select 'DEFAULTER', 'Did not pay the bill', legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name, email, phone,
--        bank_name, account_holder, account_number, ifsc, country, tax_number, bank_code,
--        (select image from specimens s where s.pan = o.pan and s.kind = 'SIGNATURE')
-- from original_details o where legal_name ilike '%nilgiri%' limit 1;

-- 15. TAKE SOMEBODY OFF THE FRAUD LIST. Use the number from query 11.
-- delete from fraud_vendors where fraud_code = 'F-0025';

-- 16. Is one of the vendors we already work with on the fraud list? The same PAN, tax number or bank account.
select v.vendor_code, v.legal_name, f.fraud_code, f.kind, f.legal_name as on_the_fraud_list, f.reason
from vendors v join fraud_vendors f on f.pan = v.pan or f.account_number = v.account_number
     or (f.tax_number = v.tax_number and f.country = v.country) order by v.vendor_code;

-- 17. What the Case Investigator has done, newest first. It only looks, so there is nothing to change in here.
select c.ref, c.vendor_name, i.status, i.started_by, jsonb_array_length(i.steps) as steps, jsonb_array_length(coalesce(i.report -> 'findings', '[]')) as findings,
       i.removed as points_left_out, i.ai_calls, i.model, round(extract(epoch from i.finished_at - i.started_at)::numeric, 1) as seconds, i.problem, i.report ->> 'summary' as summary, i.created_at
from investigations i join cases c on c.id = i.case_id order by i.created_at desc;
