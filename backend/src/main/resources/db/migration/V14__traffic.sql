-- How much went out with a question to the AI. A free server may only send so much in a month.
alter table ai_calls add column sent_bytes bigint not null default 0;
