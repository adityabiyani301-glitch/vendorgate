-- Stand-ins for the tax offices and banks of other countries. All data is made up, like in tax_registry and bank_registry.
create table tax_registry_abroad (
  country     text not null,
  tax_number  text not null,
  legal_name  text not null,
  status      text not null,
  primary key (country, tax_number)
);
create table bank_registry_abroad (
  account_number  text primary key,
  bank_code       text not null,
  holder_name     text not null,
  bank_name       text not null
);
