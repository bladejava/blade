create table project(
    id         bigint generated always as identity primary key,
    name       text not null,
    owner      bigint not null references blade_user on delete cascade,
    created_at timestamptz not null default now()
);

create table member(
    project bigint not null references project on delete cascade,
    person  bigint not null references blade_user on delete cascade,
    role    text not null default 'MEMBER',
    primary key (project, person)
);

create table invite(
    id          uuid primary key,
    project     bigint not null references project on delete cascade,
    email       text not null,
    invited_by  bigint not null references blade_user on delete cascade,
    accepted_at timestamptz,
    created_at  timestamptz not null default now()
);

create table attachment(
    id         bigint generated always as identity primary key,
    project    bigint not null references project on delete cascade,
    author     bigint not null references blade_user on delete cascade,
    file       uuid not null,
    created_at timestamptz not null default now()
);

create table comment(
    id         bigint generated always as identity primary key,
    project    bigint not null references project on delete cascade,
    author     bigint not null references blade_user on delete cascade,
    body       text not null,
    created_at timestamptz not null default now()
);
