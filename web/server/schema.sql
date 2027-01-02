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
alter table playlists add column if not exists hidden_tracks jsonb not null default '[]';
alter table playlists add column if not exists rules jsonb not null default '[]';
alter table playlists add column if not exists children jsonb not null default '[]';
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

-- Messages are private to their two participants. Store references, never audio or arbitrary URLs.
create table if not exists direct_messages (
  seq bigint generated always as identity primary key,
  sender text not null references "user"(id) on delete cascade,
  recipient text not null references "user"(id) on delete cascade,
  client_id uuid not null,
  body text not null check (char_length(body) <= 2000),
  attachment jsonb,
  created_at timestamptz not null default now(),
  seen_at timestamptz,
  check (sender <> recipient),
  check (body <> '' or attachment is not null),
  unique(sender, client_id)
);
create index if not exists messages_pair on direct_messages(sender, recipient, seq desc);
create index if not exists messages_received on direct_messages(recipient, seq desc);
create index if not exists messages_sent on direct_messages(sender, created_at desc);
create index if not exists messages_unread on direct_messages(recipient, sender, seq) where seen_at is null;

create table if not exists stratos_migrations (
  name text primary key,
  applied_at timestamptz not null default now()
);

create table if not exists listening_rooms (
  id uuid primary key,
  owner_id text not null references "user"(id) on delete cascade,
  guest_id text references "user"(id) on delete cascade,
  revision int not null default 1,
  state jsonb not null,
  changed_at timestamptz not null default now(),
  check (owner_id <> guest_id)
);
create index if not exists rooms_owner on listening_rooms(owner_id, changed_at desc);
create index if not exists rooms_guest on listening_rooms(guest_id, changed_at desc);

create table if not exists playback_backups (
  user_id text primary key references "user"(id) on delete cascade,
  data jsonb not null
);

create index if not exists rooms_participants on listening_rooms using gin ((state->'members'));

-- Only accounts which explicitly turn on history sync create a generation.
create table if not exists history_generations (
  user_id text primary key references "user"(id) on delete cascade,
  generation uuid not null
);
create table if not exists music_plays (
  user_id text not null references history_generations(user_id) on delete cascade,
  event_id text not null,
  revision bigserial not null,
  data jsonb not null,
  primary key(user_id,event_id)
);
create index if not exists plays_delta on music_plays(user_id,revision);

create table if not exists queue_handoffs (
  user_id text primary key references "user"(id) on delete cascade,
  revision uuid not null,
  data jsonb not null,
  created_at timestamptz not null default now()
);

-- Private three-way merge baseline. Never included in the public playlist response.
alter table playlists add column if not exists room_draft jsonb;
