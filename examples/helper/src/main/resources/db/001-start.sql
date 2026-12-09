create table doc(
    id    bigint generated always as identity primary key,
    title text not null,
    body  text not null
);
create index doc_search_idx on doc using gin (to_tsvector('english', title || ' ' || body));

create table orders(
    id         bigint generated always as identity primary key,
    customer   bigint not null references blade_user on delete cascade,
    item       text not null,
    amount     numeric(10, 2) not null,
    status     text not null default 'PAID',
    created_at timestamptz not null default now()
);
