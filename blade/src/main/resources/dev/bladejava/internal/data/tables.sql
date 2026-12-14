-- Blade's own tables. Times that decide whether a server is alive use clock_timestamp(), all others now(), which tests can move.
create table blade_meta(
    key   text primary key,
    value text not null
);

create table blade_change(
    name    text primary key,
    sql     text not null,
    made_at timestamptz not null default now()
);

create table blade_user(
    id                 bigint generated always as identity primary key,
    name               text not null,
    email              text unique,           -- none for a guest or external-only login
    password_hash      text,                  -- PBKDF2-HMAC-SHA256 600,000 rounds
    admin              boolean not null default false,
    guest              boolean not null default false,
    email_verified     boolean not null default false,
    email_verified_at  timestamptz,
    blocked            boolean not null default false,
    roles              text[] not null default '{}',
    totp_secret        text,                  -- AES-256-GCM encrypted Base32 secret
    totp_enabled       boolean not null default false,
    totp_last_step     bigint,                -- last accepted 30s TOTP step (replay protection)
    totp_failures      int not null default 0,
    totp_locked_until  timestamptz,
    created_at         timestamptz not null default now()
);

create table blade_login(
    user_id    bigint not null references blade_user on delete cascade,
    login      text not null,
    login_id   text not null,
    created_at timestamptz not null default now(),
    primary key (login, login_id)
);
create index on blade_login(user_id);

-- What the program may read and join. A login is told apart by the service and the id that it gave, never by address.
create view users as select id, name, email from blade_user;
create view logins as select user_id, login, login_id from blade_login;

create table blade_session(
    hash        text primary key, -- of the token, so that reading this table lets nobody in
    person      bigint not null references blade_user on delete cascade,
    pending_2fa boolean not null default false,
    expires     boolean not null default true,
    seen_at     timestamptz not null default now() -- to the day
);
create index on blade_session(person);

create table blade_token(
    id           bigint generated always as identity primary key,
    person       bigint not null references blade_user on delete cascade,
    name         text not null,
    hash         text not null unique,
    created_at   timestamptz not null default now(),
    last_used_at timestamptz
);
create index on blade_token(person);

create table blade_recovery_code(
    id     bigint generated always as identity primary key,
    person bigint not null references blade_user on delete cascade,
    hash   text not null,
    used   boolean not null default false
);
create index on blade_recovery_code(person) where not used;

create table blade_link(
    hash       text primary key,
    kind       text not null, -- invite, reset, first_admin
    person     bigint references blade_user on delete cascade,
    created_by bigint references blade_user on delete set null,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null,
    used_at    timestamptz
);

create table blade_email_code(
    id         bigint generated always as identity primary key,
    email      text not null,
    code_hash  text not null,
    link_hash  text not null unique,
    name       text,
    invite     text,
    attempts   int not null default 0,
    expires_at timestamptz not null,
    used_at    timestamptz,
    created_at timestamptz not null default now()
);
create index on blade_email_code(email) where used_at is null;
create index on blade_email_code(expires_at);

create table blade_oauth_state(
    state         text primary key, -- a hash of it and of the browser's cookie
    login         text not null,
    person        bigint references blade_user on delete cascade,
    back          text not null,
    invite        text,
    code_verifier text,
    nonce         text,
    created_at    timestamptz not null default now()
);

-- MCP OAuth 2.1 dynamic clients, short-lived single-use authorization codes, and bearer tokens.
create table blade_oauth_client(
    client_id     text primary key,
    name          text not null,
    redirect_uris text[] not null,
    created_at    timestamptz not null default now()
);

create table blade_oauth_code(
    hash           text primary key,
    client_id      text not null,
    client_name    text not null,
    redirect_uri   text not null,
    person         bigint not null references blade_user on delete cascade,
    code_challenge text not null,
    scope          text not null default '',
    expires_at     timestamptz not null,
    created_at     timestamptz not null default now()
);
create index on blade_oauth_code(expires_at);

create table blade_oauth_token(
    id           bigint generated always as identity primary key,
    person       bigint not null references blade_user on delete cascade,
    client_id    text not null,
    client_name  text not null,
    hash         text not null unique,
    scope        text not null default '',
    created_at   timestamptz not null default now(),
    last_used_at timestamptz,
    expires_at   timestamptz not null,
    revoked_at   timestamptz
);
create index on blade_oauth_token(person);
create index on blade_oauth_token(hash) where revoked_at is null;

create table blade_settings(
    name       text primary key,
    version    bigint not null default 1,
    values     jsonb not null,
    updated_at timestamptz not null default now()
);

create table blade_settings_audit(
    id         bigint generated always as identity primary key,
    setting    text not null,
    field      text not null,
    person     bigint references blade_user on delete set null,
    actor      text not null,
    is_secret  boolean not null default false,
    changed_at timestamptz not null default now()
);

-- One version of the program, with its SQL. A higher number is newer.
create table blade_build(
    id     text primary key,
    number bigint generated always as identity,
    sql    text not null
);

create table blade_server(
    id      uuid primary key,
    build   text not null references blade_build,
    seen_at timestamptz not null
);

-- Writes without a Job that came with an Idempotency-Key.
create table blade_call(
    person  bigint,
    action  text not null,
    key     text not null,
    input   text not null,
    result  text not null,
    made_at timestamptz not null default now(),
    unique nulls not distinct (person, action, key)
);
create index on blade_call(made_at);

create table blade_job(
    id            bigint generated always as identity primary key,
    action        text not null,
    key           text not null,
    person        bigint,           -- who started it; none for the clock
    caller        text,             -- that user as JSON, as they were then
    input         text not null,    -- empty once it is forgotten, BLADE_JOB_DAYS after the end
    request       text,             -- sanitized request metadata for jobs taking Request
    state         text not null,
    reason        text,             -- the question, or why it sleeps, waits for a setting, or is stuck
    asked         bigint,           -- the user who is asked; none for an admin or role
    asked_role    text,             -- role asked when job.ask("finance", ...)
    unset_setting text,             -- settings record name when state = 'UNSET'
    hears         text,             -- while it listens: the key, or none for the user who started it
    cure          text,             -- what lets a stuck job go on
    task          text,             -- the method of a once that may have happened
    position      int,              -- of the step that the question or the once is
    not_before    timestamptz,      -- when "not happened" can be answered
    result        text,
    wake_at       timestamptz,      -- when a server should go on with it
    owner         uuid,             -- the server that runs it
    claim         int not null default 0, -- counts the owners, so that an old one can change nothing
    tried         text[] not null default '{}', -- builds that got it stuck
    alert_at      timestamptz,      -- when a person must be told
    started_at    timestamptz not null default now(),
    ended_at      timestamptz,
    unique nulls not distinct (person, action, key)
);
create index on blade_job(wake_at) where wake_at is not null;
create index on blade_job(ended_at) where input <> '';
create index on blade_job(ended_at) where state = 'DONE';
create index on blade_job(owner) where owner is not null;
create index on blade_job(alert_at) where alert_at is not null;
create index on blade_job(id) where state = 'STUCK';
create index on blade_job(id) where state = 'UNSET';
create index on blade_job(asked) where state = 'ASKING';
create index on blade_job(asked_role) where state = 'ASKING' and asked_role is not null;
create index on blade_job(person) where state not in ('DONE', 'FAILED');

create table blade_step(
    job      bigint not null,
    position int not null,
    kind     text not null,
    name     text not null,
    input    text not null,
    state    text not null,
    result   text,
    tries    int not null,
    begun_at timestamptz not null default now(),
    primary key (job, position)
);

create table blade_at(
    action text primary key,
    cron   text not null,
    due    timestamptz not null
);

-- Calls counted for @Write(limit = ...), guests made, and tries to sign in, in windows such as one day.
create table blade_limit(
    action text not null,
    who    text not null,        -- user:17, ip:203.0.113.5, all, or wrong: and the hash of an email address
    since  timestamptz not null,
    count  int not null,
    primary key (action, who, since)
);

-- What was said to jobs: by the user who started one, to that job; through Job.say, to whoever hears the key.
create table blade_message(
    id      bigint generated always as identity primary key,
    job     bigint,
    key     text,
    value   text not null,
    idem    text,                -- the Idempotency-Key of a user's message
    taken   boolean not null default false,
    said_at timestamptz not null default now(),
    unique (job, idem)
);
create index on blade_message(job, id) where job is not null and not taken;
create index on blade_message(key, id) where key is not null and not taken;
create index on blade_job(id) where state = 'LISTENING';
create index on blade_job(hears) where state = 'LISTENING' and hears is not null;

-- Server and client errors, plus aggregated counts by code place.
create table blade_error(
    id      bigint generated always as identity primary key,
    person  bigint,
    source  text not null default 'client',
    place   text not null default '',
    message text not null,
    stack   text,
    info    text,
    url     text,
    made_at timestamptz not null default now()
);
create index on blade_error(made_at desc);

create table blade_error_place(
    place      text primary key,
    source     text not null,
    message    text not null,
    count      bigint not null default 1,
    first_seen timestamptz not null default now(),
    last_seen  timestamptz not null default now()
);
create index on blade_error_place(last_seen desc);

-- Uploaded files. Stored in Postgres by default, or in S3/R2 object storage when configured (data is empty bytea when storage_key is set).
create table blade_file(
    id           uuid primary key,
    owner        bigint references blade_user on delete cascade,
    name         text not null,
    content_type text not null,
    size         bigint not null,
    data         bytea not null default ''::bytea,
    storage_key  text,
    is_public    boolean not null default false,
    created      timestamptz not null default now()
);
create index on blade_file(owner);
-- What each owner keeps in blade_file, so a quota reads one row instead of adding up every file. Kept by the trigger.
create table blade_file_usage(
    owner bigint unique nulls not distinct references blade_user on delete cascade,
    bytes bigint not null default 0
);
create function blade_file_usage() returns trigger language plpgsql as $$
begin
    if tg_op <> 'INSERT' and old.owner is null then
        update blade_file_usage set bytes = bytes - old.size where owner is null;
    elsif tg_op <> 'INSERT' then
        update blade_file_usage set bytes = bytes - old.size where owner = old.owner;
    end if;
    if tg_op <> 'DELETE' then
        insert into blade_file_usage(owner, bytes) values(new.owner, new.size)
        on conflict (owner) do update set bytes = blade_file_usage.bytes + excluded.bytes;
    end if;
    return null;
end $$;
create trigger blade_file_usage after insert or delete or update of owner, size on blade_file
    for each row execute function blade_file_usage();

-- Transactional mail outbox. Written in the caller's transaction and delivered in the background.
create table blade_mail(
    id         bigint generated always as identity primary key,
    recipient  text not null,
    subject    text not null,
    plain_body text not null,
    html_body  text not null,
    state      text not null default 'PENDING',
    tries      int not null default 0,
    next_at    timestamptz not null default now(),
    last_error text,
    created_at timestamptz not null default now(),
    sent_at    timestamptz
);
create index on blade_mail(next_at) where state = 'PENDING';

-- Recorded model calls for job.think: model name, token usage, latency, and daily spending limits.
create table blade_model_call(
    id            bigint generated always as identity primary key,
    job           bigint not null,
    step_position int not null,
    person        bigint,
    guest         boolean not null default false,
    model         text not null,
    input_tokens  int not null default 0,
    output_tokens int not null default 0,
    duration_ms   bigint not null default 0,
    created_at    timestamptz not null default now()
);
create index on blade_model_call(created_at);
create index on blade_model_call(person, created_at) where person is not null;
create index on blade_model_call(created_at) where guest;
