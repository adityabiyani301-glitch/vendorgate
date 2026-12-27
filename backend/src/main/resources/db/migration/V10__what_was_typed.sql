-- What a person had typed in when this check ran. When other papers come in later, it shows what that person had on the screen.
alter table runs add column typed jsonb;
