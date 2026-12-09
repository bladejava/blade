create table slot(
    id        bigint generated always as identity primary key,
    starts_at timestamptz not null unique,
    price     numeric(10, 2) not null check (price > 0)
);

create table booking(
    id        bigint generated always as identity primary key,
    slot      bigint not null references slot,
    guest     bigint not null references blade_user,
    status    text not null default 'ASKED',
    pay_url   text,
    to_pay_at timestamptz
);
create index on booking(slot);
create index on booking(guest);
