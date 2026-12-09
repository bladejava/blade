create table photo(
    id         bigint generated always as identity primary key,
    person     bigint not null references blade_user on delete cascade,
    original   uuid not null,
    cutout     uuid,
    created_at timestamptz not null default now()
);
create index on photo(person);

-- Photos bought and used. What is left is the free ones plus the sum.
create table credit(
    id      bigint generated always as identity primary key,
    person  bigint not null references blade_user on delete cascade,
    amount  int not null,
    photo   bigint unique references photo, -- one photo is charged once
    payment text unique                     -- one payment counts once
);
create index on credit(person);
