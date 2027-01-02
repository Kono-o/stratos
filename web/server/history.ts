import {z} from "zod";
import {HTTPException} from "hono/http-exception";
import {pool,query} from "./db.ts";

const play=z.strictObject({
  event:z.string().regex(/^[a-f0-9]{32}$/),trackId:z.string().regex(/^yt:[\w-]{11}$/),
  at:z.int().nonnegative(), listenedMs:z.int().min(10000).max(604800000),
  title:z.string().max(400),artist:z.string().max(400),album:z.string().max(400).optional(),
  genre:z.string().max(100).optional(),releaseDate:z.string().max(50).optional(),
  offsetMinutes:z.int().min(-1080).max(1080).optional()
});
export const historyRequest=z.strictObject({
  generation:z.uuid(),cursor:z.int().nonnegative(),events:z.array(play).max(100)
}).refine(input=>new Set(input.events.map(e=>e.event)).size===input.events.length);

export async function startHistory(uid:string) {
  const [row]=await query(`insert into history_generations(user_id,generation) values($1,$2)
    on conflict(user_id) do update set generation=history_generations.generation returning generation`,
    [uid,crypto.randomUUID()]);
  return row;
}
export async function historyPage(uid:string,input:z.infer<typeof historyRequest>) {
  const db=await pool.connect();
  try {
    await db.query("begin");
    // Serialize revision allocation and deletion per account so no late commit falls behind a cursor.
    const lock=await db.query("select generation from history_generations where user_id=$1 for update",[uid]);
    if(lock.rows[0]?.generation!==input.generation) throw new HTTPException(409,{message:"Account history was cleared"});
    if(input.events.length) await db.query(`insert into music_plays(user_id,event_id,data)
      select $1, e->>'event', e from jsonb_array_elements($2::jsonb) e
      on conflict(user_id,event_id) do update set data=excluded.data,revision=excluded.revision
      where music_plays.data->>'trackId'=excluded.data->>'trackId'
        and music_plays.data->>'at'=excluded.data->>'at'
        and (music_plays.data->>'listenedMs')::bigint < (excluded.data->>'listenedMs')::bigint`,[uid,JSON.stringify(input.events)]);
    const {rows}=await db.query(`select revision,data from music_plays
      where user_id=$1 and revision>$2 order by revision limit 101`,[uid,input.cursor]);
    await db.query("commit");
    const page=rows.slice(0,100);
    return {cursor:Number(page.at(-1)?.revision??input.cursor),events:page.map(row=>row.data),more:rows.length>100};
  } catch(error) {
    await db.query("rollback");
    throw error;
  } finally {db.release();}
}
