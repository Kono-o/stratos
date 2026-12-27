-- Better Auth creates "user", "session", "account", "verification" and "rateLimit" first.
create table if not exists follows (
  follower text not null references "user"(id) on delete cascade,
  followee text not null references "user"(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (follower, followee),
  check (follower <> followee)
);
create index if not exists follows_followee on follows (followee);

create table if not exists blocks (
  blocker text not null references "user"(id) on delete cascade,
  blocked text not null references "user"(id) on delete cascade,
  created_at timestamptz not null default now(),
  primary key (blocker, blocked),
  check (blocker <> blocked)
);
create index if not exists blocks_blocked on blocks (blocked);

create table if not exists playlists (
  id uuid primary key,
  user_id text not null references "user"(id) on delete cascade,
  name text not null check (char_length(name) between 1 and 100),
  description text not null default '' check (char_length(description) <= 500),
  is_public boolean not null default false,
  tracks jsonb not null default '[]',
  updated_at bigint not null,
  deleted boolean not null default false
);
create index if not exists playlists_owner on playlists (user_id, updated_at desc);
create index if not exists playlists_public on playlists (user_id, updated_at desc) where is_public and not deleted;

create table if not exists saved_items (
  user_id text not null references "user"(id) on delete cascade,
  kind text not null check (kind in ('track', 'album', 'artist')),
  item_id text not null,
  data jsonb not null,
  at bigint not null,
  removed boolean not null default false,
  primary key (user_id, kind, item_id)
);

create table if not exists reports (
  id bigint generated always as identity primary key,
  reporter text references "user"(id) on delete set null,
  subject text references "user"(id) on delete cascade,
  playlist_id uuid,
  reason text not null check (char_length(reason) between 1 and 1000),
  created_at timestamptz not null default now()
);
