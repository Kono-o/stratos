-- Single cutover. The receipt commits with the wipe and prevents replays.
-- No CASCADE: unexpected dependencies must abort, never clear unrelated data.
begin;
set local lock_timeout = '5s';
do $cutover$
begin
  insert into stratos_migrations (name) values ('username-v1') on conflict do nothing;
  if found then
    truncate table recovery_codes, old_handles, privacy, share_links, limits, queue_handoffs, music_plays, history_generations, playback_backups, listening_rooms, direct_messages, reports, saved_items, playlists, blocks, follows,
      "session", "account", "verification", "rateLimit", "user" restart identity;
    if exists(select from "user") or exists(select from "session") then
      raise exception 'Account reset incomplete';
    end if;
  end if;
end $cutover$;
commit;
