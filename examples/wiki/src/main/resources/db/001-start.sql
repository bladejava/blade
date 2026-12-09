create table page(
    id      bigint generated always as identity primary key,
    title   text not null,
    text    text not null,
    version int not null default 1 -- goes up with each change, so nobody overwrites what they have not seen
);
