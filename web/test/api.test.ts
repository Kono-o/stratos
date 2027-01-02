import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { after, before, test } from "node:test";
import type { app as App } from "../server/app.ts";
import { startLocal } from "./local.ts";

let app: typeof App;
const tokens: Record<string, string> = {};
let ip = 0;

async function call(who: string | null, method: string, path: string, body?: unknown) {
  const response = await app.request(`http://localhost:3000/api${path}`, {
    method,
    headers: {
      "Content-Type": "application/json", "x-forwarded-for": `10.0.0.${++ip % 250}`,
      ...(who && { Authorization: `Bearer ${tokens[who]}` }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  return { status: response.status, body: await response.json().catch(() => null), headers: response.headers };
}
const track = (n: number) => ({ id: `audius:${n}`, title: `Track ${n}`, artist: "Artist", art: `https://img/${n}`, durationMs: 1000 });
const list = (over = {}) => ({ id: randomUUID(), name: "Night", isPublic: true, updatedAt: 1000, tracks: [track(1), track(2)], ...over });

before(async () => {
  assert.ok(!process.env.DATABASE_URL, "Use an isolated in-memory database for tests");
  app = await startLocal();
  process.env.STRATOS_TEST_MEMORY = "yes";
  for (const name of ["ada", "ben", "cyd"]) {
    const made = await call(null, "POST", "/auth/sign-up/username", { password: "correct horse", username: name });
    assert.equal(made.status, 200, JSON.stringify(made.body));
    tokens[name] = made.body.token;
  }
});
after(() => setTimeout(() => process.exit(), 50).unref());

test("private playback backups and playback advancing on a shared clock",async()=>{
  const path="/playback-backup";
  assert.equal((await call("ada","PUT",path,{version:1,groups:[["local:x","local:y"]]})).status,400);
  assert.equal((await call("ada","PUT",path,{version:1,collections:{demo:{crossfade:4}}})).status,200);
  assert.equal((await call("ben","GET",path)).status,404);
  assert.equal((await call("ada","GET",path)).body.collections.demo.crossfade,4);
  await call("ada","DELETE",path);
  assert.equal((await call("ada","GET",path)).status,404);
  const r="/rooms/"+(await call("ada","POST","/rooms",{name:"Playback",kind:"device"})).body.id;
  const a={id:"yt:abcdefghijk",title:"A",artist:"B",durationMs:1000};
  const b={...a,id:"yt:zyxwvutsrqp",durationMs:90000};
  await call("ada","POST",r,{revision:1,action:"append",tracks:[a,b]});
  const next=await call("ada","POST",r,{revision:2,action:"play",id:a.id,position:1100});
  assert.equal(next.body.current,b.id);
  assert.ok(next.body.position>=100);
  await call("ada","POST",r,{revision:3,action:"close"});
});

test("history pages converge after retries, updates and account deletion barriers",async()=>{
  const start=async(user:string)=>(await call(user,"POST","/history/start")).body.generation;
  const generation=await start("ada");
  assert.equal(await start("ada"),generation);
  const send=(events:unknown[],cursor=0)=>call("ada","POST","/history",{events,cursor,generation});
  const event=(i:number)=>({event:i.toString(16).padStart(32,"0"),trackId:"yt:abcdefghijk",at:1000+i,
    title:"Example",artist:"Artist",listenedMs:12000,offsetMinutes:330});
  assert.equal((await send([{...event(0),trackId:"local:file"}])).status,400);
  assert.equal((await send([event(0),event(0)])).status,400);
  const first=await send(Array.from({length:100},(_,i)=>event(i)));
  assert.equal(first.body.events.length,100);
  const next=await send([event(100),event(0)],first.body.cursor);
  assert.deepEqual(next.body.events,[event(100)]);
  assert.equal((await send([])).body.more,true);
  const longer={...event(0),listenedMs:18000};
  const update=await send([longer],next.body.cursor);
  assert.deepEqual(update.body.events,[longer]);
  assert.deepEqual((await send([event(0)],update.body.cursor)).body.events,[]);
  assert.deepEqual((await call("ben","POST","/history",{generation:await start("ben"),cursor:0,events:[]})).body.events,[]);
  await call("ada","DELETE","/history");
  assert.equal((await send([event(1)])).status,409);
  const renewed=await start("ada");
  assert.notEqual(renewed,generation);
  assert.equal((await send([event(2)])).status,409);
  assert.deepEqual((await call("ada","POST","/history",{generation:renewed,cursor:0,events:[]})).body.events,[]);
});

test("queue handoff stays private, preserves duplicates and can only be claimed once",async()=>{
  const track={id:"yt:abcdefghijk",title:"A",artist:"B",durationMs:10000};
  const data={tracks:[track,track],index:1,pins:[1],playing:false,positionMs:800};
  const put=(over={})=>call("ada","PUT","/handoff",{...data,...over});
  assert.equal((await put({index:2})).status,400);
  assert.equal((await put({ranks:[0,0]})).status,400);
  assert.equal((await put({repeat:2,ranks:[1,0]})).status,200);
  assert.equal((await put({tracks:[track,{...track,id:"local:secret"}]})).status,400);
  const first=await put();
  assert.equal((await call("ben","GET","/handoff")).status,404);
  assert.deepEqual((await call("ada","GET","/handoff")).body.data,data);
  const second=await put({positionMs:900});
  const claim=(revision:string)=>call("ada","DELETE","/handoff/"+revision);
  assert.equal((await claim(first.body.revision)).status,409);
  assert.equal((await claim(second.body.revision)).status,200);
  assert.equal((await claim(second.body.revision)).status,409);
});

test("device management revokes only another session for this account",async()=>{
  const login=await call(null,"POST","/auth/sign-in/username",{username:"ada",password:"correct horse"});
  tokens.second=login.body.token;
  const devices=await call("ada","GET","/devices");
  assert.equal(devices.status,200);
  assert.equal(devices.body.length,2);
  assert.deepEqual(Object.keys(devices.body[0]).sort(),["agent","current","id","started"]);
  const current=devices.body.find((d:{current:boolean})=>d.current);
  const other=devices.body.find((d:{current:boolean})=>!d.current);
  assert.equal((await call("ada","DELETE","/devices/"+current.id)).status,404);
  assert.equal((await call("ben","DELETE","/devices/"+other.id)).status,404);
  assert.equal((await call("second","GET","/devices")).status,200);
  assert.equal((await call("ada","DELETE","/devices/"+other.id)).status,200);
  assert.equal((await call("second","GET","/devices")).status,401);
  assert.equal((await call("ada","GET","/devices")).body.length,1);
});

test("conditional backup updates reject concurrent writers and deleted replicas",async()=>{
  const path="/playback-backup";
  const save=(expected:string)=>call("ada","POST",path,{expected,data:{version:1}});
  const result=await save("create");
  assert.equal(result.status,200);
  assert.equal((await save("create")).status,409);
  const a=result.body.revision;
  const race=await Promise.all([save(a),save(a)]);
  assert.deepEqual(race.map(x=>x.status).sort(),[200,409]);
  const current=(await call("ada","GET",path)).body.revision;
  assert.notEqual(current,a);
  await call("ada","DELETE",path);
  assert.equal((await save(current)).status,409);
  assert.equal((await call("ada","GET",path)).status,404);
});

test("party host transfer needs consent and keeps queue, votes and permissions",async()=>{
  const path="/rooms/"+(await call("ada","POST","/rooms",{kind:"party",name:"Party",guest:"ben"})).body.id;
  const edit=(user:string,revision:number,action:string,more={})=>call(user,"POST",path,{revision,action,...more});
  assert.equal((await edit("ada",1,"offerHost",{member:"ben"})).status,400);
  await edit("ben",1,"accept");
  const song={id:"yt:abcdefghijk",title:"One",artist:"Test",durationMs:60000};
  await edit("ada",2,"append",{tracks:[song]});
  await edit("ben",3,"vote",{id:song.id});
  await edit("ada",4,"play",{id:song.id});
  assert.equal((await edit("ben",5,"acceptHost")).status,403);
  assert.equal((await edit("ada",5,"offerHost",{member:"ben"})).body.hostOffer,"ben");
  assert.equal((await call("ben","GET",path)).body.canAcceptHost,true);
  await edit("ben",6,"cancelHost");
  assert.equal((await edit("ben",7,"acceptHost")).status,403);
  await edit("ada",7,"offerHost",{member:"ben"});
  assert.equal((await edit("ben",6,"acceptHost")).status,409);
  const result=await edit("ben",8,"acceptHost");
  assert.equal(result.body.owner,"ben");
  assert.equal(result.body.mine,true);
  assert.equal(result.body.current,song.id);
  assert.equal(result.body.votes[song.id],1);
  assert.equal(result.body.members[0].handle,"ada");
  assert.equal((await edit("ada",9,"pause",{id:song.id})).status,403);
  assert.equal((await edit("ben",9,"pause",{id:song.id})).status,200);
  await edit("ben",10,"close");
});

test("taste comparison needs two opt-ins and withdrawal hides both profiles",async()=>{
  const path="/rooms/"+(await call("ada","POST","/rooms",{kind:"blend",name:"Taste",guest:"ben"})).body.id;
  const share=(user:string,revision:number,label:string)=>call(user,"POST",path,{revision,action:"taste",profile:[{category:"Genre",label,percent:50}]});
  assert.equal((await share("ada",1,"Quiet")).status,403);
  await call("ben","POST",path,{revision:1,action:"accept"});
  assert.equal((await share("ada",2,"Quiet")).body.yourTaste[0].label,"Quiet");
  assert.deepEqual((await call("ben","GET",path)).body.peerTaste,[]);
  assert.equal((await share("ben",3,"Fast")).body.peerTaste[0].label,"Quiet");
  assert.equal((await call("ada","GET",path)).body.peerTaste[0].label,"Fast");
  await call("ben","POST",path,{revision:4,action:"forgetTaste"});
  assert.deepEqual((await call("ben","GET",path)).body.peerTaste,[]);
  assert.deepEqual((await call("ada","GET",path)).body.peerTaste,[]);
  await call("ada","POST",path,{revision:5,action:"close"});
});

test("shared rules are private until acceptance and require edit rights and a current revision",async()=>{
  const path="/rooms/"+(await call("ada","POST","/rooms",{kind:"playlist",name:"Rules",guest:"ben",editor:false})).body.id;
  const sections=[{name:"Quiet",maxBpm:80,groups:[{conditions:[{field:"GENRE",text:"ambient"}]}]}];
  const post=(user:string,revision:number,action:string,more={})=>call(user,"POST",path,{revision,action,...more});
  assert.equal((await post("ada",1,"rules",{sections:[{minBpm:200,maxBpm:100}]})).status,400);
  assert.deepEqual((await post("ada",1,"rules",{sections})).body.sections,sections);
  const watched=async()=> (await call("ben","POST","/sync",{supportsConditions:true,watchedRooms:[path.split("/").at(-1)]})).body.shared;
  assert.deepEqual(await watched(),[]);
  assert.equal((await call("ben","GET",path)).body.sections,undefined);
  assert.deepEqual((await post("ben",2,"accept")).body.sections,sections);
  assert.deepEqual((await watched())[0].sections,sections);
  assert.equal((await post("ben",3,"rules",{sections:[]})).status,403);
  await post("ada",3,"editor",{member:"ben"});
  assert.equal((await post("ben",3,"rules",{sections:[]})).status,409);
  assert.deepEqual((await post("ben",4,"rules",{sections:[]})).body.sections,[]);
  await post("ada",5,"close");
  assert.deepEqual(await watched(),[]);
});

test("room draft baselines follow private playlists only",async()=>{
  const draft={room:randomUUID(),base:["yt:abcdefghijk"]};
  const p=list({isPublic:false});
  const post=(changes:object)=>call("ben","POST","/sync",{playlists:[{...p,...changes}]});
  const find=(reply:any)=>reply.body.playlists.find((row:any)=>row.id===p.id);
  assert.equal((await post({draft:{...draft,base:["local:private"]}})).status,400);
  assert.deepEqual(find(await post({draft})).draft,draft);
  assert.deepEqual(find(await post({updatedAt:1001})).draft,draft);
  assert.equal(find(await call("ada","POST","/sync",{})),undefined);
  assert.equal(find(await post({isPublic:true,updatedAt:1002})).draft,null);
  assert.equal((await call(null,"GET","/playlists/"+p.id)).body.draft,undefined);
});

test("shared drafts respect revisions, roles and linked queue boundaries",async()=>{
  const path="/rooms/"+(await call("ada","POST","/rooms",{kind:"playlist",name:"Draft",guest:"ben",editor:false})).body.id;
  const post=(revision:number,action:string,more={},who="ada")=>call(who,"POST",path,{revision,action,...more});
  const tracks=["a","b","c","d"].map(title=>({title,artist:"Test",id:"yt:"+title.repeat(11)}));
  const id=tracks[2].id;
  assert.equal((await post(1,"accept",{},"ben")).status,200);
  assert.equal((await post(2,"replace",{tracks},"ben")).status,403);
  assert.equal((await post(2,"replace",{tracks:[tracks[0],tracks[0]]})).status,400);
  assert.equal((await post(2,"replace",{tracks})).status,200);
  assert.equal((await post(2,"replace",{tracks})).status,409);
  assert.deepEqual((await post(3,"link",{id})).body.links,[id]);
  assert.equal((await post(4,"replace",{tracks:tracks.slice(0,3)})).status,409);
  const moved=await post(4,"up",{id:tracks[3].id});
  assert.deepEqual(moved.body.tracks.map((t:any)=>t.title),["a","c","d","b"]);
  assert.match(moved.body.history[0],/moved up c/);
  assert.deepEqual((await post(5,"remove",{id})).body.links,[]);
  assert.deepEqual((await post(6,"undo")).body.links,[id]);
  assert.deepEqual((await post(7,"unlink",{id})).body.links,[]);
  await post(8,"close");
});

test("group playlists require individual consent and immediate revocation",async()=>{
  const made=await call("ada","POST","/rooms",{kind:"playlist",name:"Group",guest:"ben"});
  const path="/rooms/"+made.body.id;
  const edit=(user:string,revision:number,action:string,more={})=>call(user,"POST",path,{revision,action,...more});
  assert.equal((await edit("ben",1,"accept")).status,200);
  assert.equal((await edit("ada",2,"invite",{member:"cyd"})).body.members.length,2);
  assert.equal((await call("cyd","GET",path)).body.tracks,undefined);
  assert.equal((await edit("cyd",3,"accept")).body.editor,false);
  const tracks=[{id:"yt:abcdefghijk",title:"Example",artist:"Artist"}];
  assert.equal((await edit("cyd",4,"append",{tracks})).status,403);
  await edit("ada",4,"editor",{member:"cyd"});
  assert.equal((await edit("cyd",5,"append",{tracks})).body.tracks.length,1);
  assert.equal((await edit("ada",6,"revoke",{member:"cyd"})).status,200);
  assert.equal((await call("cyd","GET",path)).status,404);
  await edit("ben",7,"close");
  assert.equal((await call("ben","GET",path)).status,404);
  await edit("ada",8,"close");
});

test("room invites, roles, concurrent edits and revocation", async () => {
  const t={id:"yt:abcdefghijk",title:"A",artist:"B"};
  const made=await call("ada","POST","/rooms",{name:"Together",kind:"party",guest:"ben",editor:false});
  assert.equal(made.status,200,JSON.stringify(made.body));
  const p="/rooms/"+made.body.id;
  const edit=(who:string,revision:number,action:string,more={})=>call(who,"POST",p,{revision,action,...more});
  assert.equal((await call("cyd","GET",p)).status,404);
  assert.equal((await edit("ada",1,"append",{tracks:[t]})).status,200);
  assert.equal((await call("ben","GET",p)).body.tracks,undefined);
  assert.equal((await edit("ben",2,"accept")).status,200);
  assert.equal((await edit("ben",3,"remove",{id:t.id})).status,403);
  assert.equal((await edit("ada",3,"editor")).status,200);
  assert.equal((await edit("ben",3,"remove",{id:t.id})).status,409);
  assert.equal((await edit("ben",4,"remove",{id:t.id})).status,200);
  assert.equal((await edit("ada",5,"undo")).body.tracks[0].id,t.id);
  assert.equal((await edit("ben",6,"play",{id:t.id})).status,403);
  assert.equal((await edit("ada",6,"play",{id:t.id,position:2000})).body.playing,true);
  assert.equal((await edit("ben",7,"vote",{id:t.id})).body.votes[t.id],1);
  const summaries=(await call("ben","GET","/rooms")).body;
  assert.equal(summaries.length,1);
  assert.equal(summaries[0].accepted,true);
  assert.equal(summaries[0].tracks,undefined);
  const results=await Promise.all([edit("ada",8,"listener"),edit("ben",8,"vote",{id:t.id})]);
  assert.deepEqual(results.map(x=>x.status).sort(),[200,409]);
  await call("ben","PUT","/people/ada/block");
  assert.equal((await call("ben","GET",p)).status,404);
  await call("ben","DELETE","/people/ada/block");
});
test("private devices and mutual blend disclosure",async()=>{
  const open=async(kind:string,guest:string)=>(await call("ada","POST","/rooms",{name:"Test",kind,guest})).body.id;
  const d=await open("device","");
  assert.ok(d);
  assert.equal((await call("ben","GET","/rooms/"+d)).status,404);
  const path="/rooms/"+await open("blend","ben");
  const t={id:"yt:abcdefghijk",title:"A",artist:"B",genre:"Jazz",decade:1980};
  await call("ben","POST",path,{action:"accept",revision:1});
  const first=await call("ada","POST",path,{revision:2,action:"picks",tracks:[t]});
  assert.deepEqual(first.body.tracks,[]);
  const mix=await call("ben","POST",path,{revision:3,action:"picks",tracks:[t,{...t,id:"yt:12345678901"}]});
  assert.equal(mix.body.compatibility,50);
  assert.deepEqual(first.body.sharedArtists,[]);
  assert.deepEqual(mix.body.scores,[50]);
  assert.deepEqual(mix.body.sharedArtists,["b"]);
  assert.deepEqual(mix.body.sharedGenres,["jazz"]);
  assert.deepEqual(mix.body.sharedDecades,[1980]);
  assert.deepEqual(first.body.sharedGenres,[]);
  assert.equal(mix.body.tracks.length,2);
  assert.equal((await call("ben","POST",path,{revision:4,action:"close"})).status,200);
  assert.equal((await call("ada","GET",path)).status,404);
});
test("signs in with a handle and rejects wrong passwords, reserved and taken handles", async () => {
  assert.equal((await call(null, "POST", "/auth/sign-in/username", { username: "Ada", password: "correct horse" })).status, 200);
  assert.equal((await call(null, "POST", "/auth/sign-in/username", { username: "ada", password: "nope nope" })).status, 401);
  for (const username of ["admin", "ada", "a b"]) {
    const made = await call(null, "POST", "/auth/sign-up/username", { password: "correct horse", username });
    assert.ok(made.status >= 400, username);
  }
});

test("private data needs a session, and no profile exposes an email or ID", async () => {
  for (const path of ["/me", "/feed", "/people?q=ada", "/blocks"]) assert.equal((await call(null, "GET", path)).status, 401);
  assert.equal((await call(null, "POST", "/sync", {})).status, 401);
  const profile = await call("ben", "GET", "/people/ada");
  assert.equal(profile.status, 200);
  assert.ok(!JSON.stringify(profile.body).includes("example.com"));
  assert.equal(profile.body.id, undefined);
});

test("sync keeps the newest edit and only touches your own playlists", async () => {
  const mine = list();
  await call("ada", "POST", "/sync", { playlists: [mine] });
  await call("ada", "POST", "/sync", { playlists: [{ ...mine, name: "Older", updatedAt: 500 }] });
  let r = await call("ada", "POST", "/sync", {});
  assert.equal(r.body.playlists.find((p: any) => p.id === mine.id).name, "Night");
  await call("ben", "POST", "/sync", { playlists: [{ ...mine, name: "Hijacked", updatedAt: 9000 }] });
  r = await call("ada", "POST", "/sync", {});
  assert.equal(r.body.playlists.find((p: any) => p.id === mine.id).name, "Night");
  assert.equal((await call("ben", "POST", "/sync", {})).body.playlists.some((p:any)=>p.id===mine.id), false);
});

test("likes sync, and a removal beats an older like", async () => {
  const like = { kind: "track", itemId: "audius:1", data: track(1), at: 100 };
  await call("ada", "POST", "/sync", { saved: [like] });
  await call("ada", "POST", "/sync", { saved: [{ ...like, at: 200, removed: true }] });
  const r = await call("ada", "POST", "/sync", { saved: [like] });
  assert.equal(r.body.saved.find((s: any) => s.itemId === "audius:1").removed, true);
});

test("empty and deleted playlists sync without a list of tracks",async()=>{
  const {tracks:_,...empty}=list({isPublic:false});
  assert.equal((await call("ada","POST","/sync",{playlists:[empty]})).status,200);
  const r=await call("ada","POST","/sync",{playlists:[{...empty,updatedAt:2000,deleted:true}]});
  assert.equal(r.body.playlists.find((p:any)=>p.id===empty.id).deleted,true);
});

test("odd text in one song cannot block a whole sync",async()=>{
  const songs=[{...track(1),title:"A\u0000B \ud800 tail",artist:"x".repeat(900),artistId:"",album:"😀".repeat(300)}];
  const p=list({name:"  "+"n".repeat(140),description:"d".repeat(900),tracks:songs,isPublic:false});
  const blank=list({name:" \u0000 ",isPublic:false});
  const r=await call("ada","POST","/sync",{playlists:[p,blank],saved:[{kind:"track",itemId:"audius:odd",data:{title:"\u0000 \udfff"},at:5}]});
  assert.equal(r.status,200,JSON.stringify(r.body));
  const stored=r.body.playlists.find((x:any)=>x.id===p.id);
  assert.equal(stored.name.length,100);
  assert.equal(stored.description.length,500);
  assert.equal(stored.tracks[0].title,"AB \ufffd tail");
  assert.equal(stored.tracks[0].artist.length,400);
  assert.ok(stored.tracks[0].album.isWellFormed());
  assert.ok(r.body.playlists.find((x:any)=>x.id===blank.id).name.length>0);
  assert.equal(r.body.saved.find((x:any)=>x.itemId==="audius:odd").data.title," \ufffd");
});

test("a device that lists what it holds only receives differences",async()=>{
  const a=list({isPublic:false}),b=list({isPublic:false}),gone=list({isPublic:false});
  const like={kind:"track",itemId:"audius:known",data:track(1),at:100};
  const old={...like,itemId:"audius:dropped"};
  await call("cyd","POST","/sync",{playlists:[a,b,gone],saved:[like,old]});
  await call("cyd","POST","/sync",{playlists:[{...gone,updatedAt:2000,deleted:true}],saved:[{...old,at:200,removed:true}]});
  const sync=async(known:unknown,extra={})=>(await call("cyd","POST","/sync",{known,...extra})).body;
  const mine=(r:any)=>r.playlists.filter((x:any)=>[a.id,b.id,gone.id].includes(x.id)).map((x:any)=>x.id).sort();
  // A new phone gets everything that still exists, without tombstones it has no use for.
  let r=await sync({playlists:{},saved:{}});
  assert.deepEqual(mine(r),[a.id,b.id].sort());
  assert.equal(r.saved.some((x:any)=>x.itemId===old.itemId),false);
  const held={playlists:Object.fromEntries(r.playlists.map((x:any)=>[x.id,x.updatedAt])),
    saved:Object.fromEntries(r.saved.map((x:any)=>[x.kind+":"+x.itemId,x.at]))};
  r=await sync(held);
  assert.deepEqual([r.playlists,r.saved,r.more],[[],[],false]);
  // Removals reach a device which still holds the item, and sent edits are always confirmed.
  r=await sync({playlists:{...held.playlists,[gone.id]:1000},saved:{...held.saved,"track:audius:dropped":100}},{playlists:[a]});
  assert.deepEqual(mine(r),[a.id,gone.id].sort());
  assert.equal(r.playlists.find((x:any)=>x.id===gone.id).deleted,true);
  assert.deepEqual(r.saved.map((x:any)=>[x.itemId,x.removed]),[["audius:dropped",true]]);
  // Links pruned by the server count as a difference for every other device.
  await call("cyd","POST","/sync",{playlists:[{...b,updatedAt:3000,children:[a.id]}]});
  const linked=(await sync(held)).playlists.find((x:any)=>x.id===b.id);
  await call("cyd","POST","/sync",{playlists:[{...a,updatedAt:4000,deleted:true}]});
  const pruned=(await sync({...held,playlists:{...held.playlists,[b.id]:linked.updatedAt}})).playlists.find((x:any)=>x.id===b.id);
  assert.deepEqual(pruned.children,[]);
});

test("a large library arrives in parts that fit in one response",async()=>{
  const long=(n:number)=>({...track(n),art:"https://img/"+"a".repeat(900)});
  const lists=Array.from({length:3},()=>list({isPublic:false,tracks:Array.from({length:1500},(_,n)=>long(n))}));
  for(const p of lists) assert.equal((await call("cyd","POST","/sync",{playlists:[p]})).status,200);
  const known:Record<string,number>={};
  const saved:Record<string,number>={};
  let rounds=0,more=true;
  while(more && rounds++<10) {
    const r=await call("cyd","POST","/sync",{known:{playlists:known,saved}});
    assert.ok(JSON.stringify(r.body).length<4_400_000);
    for(const p of r.body.playlists) known[p.id]=p.updatedAt;
    for(const x of r.body.saved) saved[x.kind+":"+x.itemId]=x.at;
    more=r.body.more;
  }
  assert.ok(rounds>1 && rounds<6,String(rounds));
  assert.ok(lists.every(p=>known[p.id]===p.updatedAt));
});

test("private playlists stay private, including after being public", async () => {
  const p = list({ isPublic: false });
  await call("ada", "POST", "/sync", { playlists: [p] });
  assert.equal((await call("ada", "GET", `/playlists/${p.id}`)).status, 200);
  for (const who of ["ben", null]) assert.equal((await call(who, "GET", `/playlists/${p.id}`)).status, 404);
  await call("ada", "POST", "/sync", { playlists: [{ ...p, isPublic: true, updatedAt: 2000 }] });
  const shared = await call(null, "GET", `/playlists/${p.id}`);
  assert.equal(shared.body.tracks.length, 2);
  assert.equal(shared.body.ownerHandle, "ada");
  await call("ada", "POST", "/sync", { playlists: [{ ...p, isPublic: false, updatedAt: 3000 }] });
  assert.equal((await call("ben", "GET", `/playlists/${p.id}`)).status, 404);
});

test("following fills the feed, and blocking hides both people from each other", async () => {
  await call("cyd", "POST", "/sync", { playlists: [list({ name: "Cyd's picks" })] });
  assert.equal((await call("ben", "PUT", "/people/cyd/follow")).status, 200);
  assert.equal((await call("ben", "PUT", "/people/ben/follow")).status, 400);
  assert.equal((await call("ben", "GET", "/feed")).body[0].name, "Cyd's picks");
  assert.equal((await call("ben", "GET", "/people/cyd")).body.followers, 1);
  assert.equal((await call("cyd", "GET", "/people/cyd/followers")).body[0].handle, "ben");
  await call("cyd", "PUT", "/people/ben/block");
  assert.equal((await call("ben", "GET", "/people/cyd")).status, 404);
  assert.equal((await call("cyd", "GET", "/people/ben")).status, 404);
  assert.equal((await call("ben", "GET", "/feed")).body.length, 0);
  assert.equal((await call("ben", "GET", "/people?q=cyd")).body.length, 0);
  assert.equal((await call("cyd", "GET", "/blocks")).body[0].handle, "ben");
});

test("profile edits are checked", async () => {
  assert.equal((await call("ada", "PATCH", "/me", { name: " ", bio: "" })).status, 400);
  assert.equal((await call("ada", "PATCH", "/me", { name: "Ada L", bio: "Engines" })).status, 200);
  assert.equal((await call("ada", "GET", "/me")).body.bio, "Engines");
});

test("deleting an account needs the password and removes everything", async () => {
  assert.equal((await call("ada", "POST", "/me/delete", { password: "wrong" })).status, 403);
  assert.equal((await call("ada", "POST", "/me/delete", { password: "correct horse" })).status, 200);
  assert.equal((await call("ben", "GET", "/people/ada")).status, 404);
  assert.equal((await call("ada", "GET", "/me")).status, 401);
});

test("only username and password are accepted, and sign-out revokes the token", async () => {
  assert.equal((await call(null, "GET", "/auth/available/BEN")).body.available, false);
  assert.equal((await call(null, "GET", "/auth/available/reader")).body.available, true);
  const credentials = { username: "  Reader ", password: "correct horse" };
  assert.equal((await call(null, "POST", "/auth/sign-up/email", credentials)).status, 410);
  assert.equal((await call(null, "POST", "/auth/sign-up/username", { ...credentials, email: "x@y.com" })).status, 400);
  const made = await call(null, "POST", "/auth/sign-up/username", credentials);
  assert.equal(made.body.user.username, "reader");
  assert.equal(made.body.user.email, undefined);
  tokens.reader = made.body.token;
  assert.equal((await call("reader", "POST", "/auth/sign-out")).status, 200);
  assert.equal((await call("reader", "GET", "/me")).status, 401);
  tokens.reader = (await call(null, "POST", "/auth/sign-in/username", credentials)).body.token;
});

test("message retries, references, read state, privacy and blocks", async () => {
  const message = { clientId: randomUUID(), body: "Hello", attachment: { kind: "track", id: "yt:abcdefghijk", title: "Title", artist: "Artist" } };
  const send = (body: unknown) => call("reader", "POST", "/messages/ben", body);
  assert.equal((await call(null, "GET", "/messages")).status, 401);
  assert.equal((await send({ ...message, attachment: { ...message.attachment, id: "local:x" } })).status, 400);
  const r = await send(message);
  assert.equal(r.status, 200);
  assert.equal((await send(message)).body.id, r.body.id);
  assert.equal((await send({ ...message, body: "different" })).status, 409);
  assert.equal((await call("ben", "GET", "/messages")).body[0].unread, 1);
  assert.equal((await call("ben", "GET", "/messages/reader")).body[0].attachment.id, message.attachment.id);
  assert.deepEqual((await call("cyd", "GET", "/messages/reader")).body, []);
  await call("ben", "POST", "/messages/reader/seen", { through: r.body.id });
  assert.equal((await call("ben", "GET", "/messages")).body[0].unread, 0);
  const p = list();
  const share = { clientId: randomUUID(), attachment: { kind: "playlist", id: p.id } };
  assert.equal((await send(share)).status, 403);
  await call("reader", "POST", "/sync", { playlists: [p] });
  assert.equal((await send(share)).status, 200);
  await call("reader", "POST", "/sync", { playlists: [{ ...p, updatedAt: 9000, isPublic: false }] });
  assert.equal((await call("ben", "GET", "/messages/reader")).body[0].attachment, null);
  assert.equal((await call("ben", "GET", "/messages/reader?before=" + r.body.id)).body.length, 0);
  await call("ben", "PUT", "/people/reader/block");
  assert.equal((await send(message)).status, 404);
  assert.deepEqual((await call("reader", "GET", "/messages")).body, []);
});

test("linked playlists sync privately and concurrent loops are pruned without copying tracks", async () => {
  const foreign = list({ isPublic: false });
  assert.equal((await call("cyd", "POST", "/sync", { playlists: [foreign] })).status, 200);
  const child = list({ isPublic: false, updatedAt: 1100 });
  const parent = list({ children: [child.id, child.id, foreign.id, randomUUID()], tracks: [], updatedAt: 1200 });
  const syncLists = async (...playlists: unknown[]) => {
    const reply = await call("ben", "POST", "/sync", { playlists });
    assert.equal(reply.status, 200);
    return (id: string) => reply.body.playlists.find((p: any) => p.id === id);
  };
  let get = await syncLists(parent, child);
  assert.deepEqual(get(parent.id).children, [child.id]);
  assert.equal(get(parent.id).isPublic, false);
  assert.deepEqual(get(parent.id).tracks, []);
  assert.equal((await call(null, "GET", "/playlists/" + parent.id)).status, 404);
  get = await syncLists({ ...child, updatedAt: 1300, children: [parent.id, child.id] });
  assert.deepEqual(get(child.id).children, []);
  assert.deepEqual(get(parent.id).children, [child.id]);
  get = await syncLists({ ...parent, updatedAt: 1400, children: undefined, isPublic: true });
  assert.deepEqual(get(parent.id).children, [child.id]);
  assert.equal(get(parent.id).isPublic, false);
  get = await syncLists({ ...child, updatedAt: 1500, deleted: true });
  assert.deepEqual(get(parent.id).children, []);
});

test("smart rules are private, validated and preserved across edits by older clients", async () => {
  const rules = [{ genre: "Jazz", fromYear: 1990, toYear: 1999, offline: true, order: "RECENT", limit: 20, mood: "calm", maxPlays: 5, minBpm: 70, minutes: 30, playedWithinDays: 30, restDays: 2, skipRestDays: 7 }];
  const p = list({ tracks: [{ ...track(7), genres: ["Jazz"], releaseDate: "1995", albumArtist: "Group" }] });
  const save = (changes: object) => call("ben", "POST", "/sync", { playlists: [{ ...p, ...changes }] });
  for (const invalid of [{ limit: 501 }, { limit: 0 }, { fromYear: 2010, toYear: 2009 }, { order: "bad" }, { minutes: 0 }, { minutes: 1441 },
    { playedWithinDays: 0 }, { skipRestDays: 3651 }, { restDays: -1 }, { playedWithinDays: 5, restDays: 5 },
    { playedWithinDays: 1, maxPlays: 0 }, { minBpm: 120, maxBpm: 119 }, { minPlays: 1, maxPlays: 0 }, { items: [] }])
    assert.equal((await save({ rules: [invalid] })).status, 400);
  const created = await save({ rules });
  assert.equal(created.status, 200);
  const stored = created.body.playlists.find((r: any) => r.id === p.id);
  assert.deepEqual(stored.rules, rules);
  assert.equal(stored.isPublic, false);
  assert.equal(stored.tracks[0].releaseDate, "1995");
  assert.deepEqual(stored.tracks[0].genres, ["Jazz"]);
  const old = await save({ updatedAt: 2000, isPublic: true });
  assert.deepEqual(old.body.playlists.find((r: any) => r.id === p.id).rules, rules);
  assert.equal((await call(null, "GET", "/playlists/" + p.id)).status, 404);
  const cleared = await save({ updatedAt: 3000, rules: [] });
  assert.equal(cleared.body.playlists.find((r: any) => r.id === p.id).isPublic, true);
  const shared = await call(null, "GET", "/playlists/" + p.id);
  assert.equal(shared.status, 200);
  assert.equal(shared.body.rules, undefined);
});

test("album references survive sync while malformed slots fall back to individual tracks", async () => {
  const albumSlot = { release: "yt:MPREb_test", position: 1, size: 2, edition: randomUUID() };
  const playlist = list({ isPublic: false, tracks: [
    { ...track(1), id: "yt:first", albumSlot, otherAlbums:[{slot:{...albumSlot,release:"yt:MPREb_other"},title:"Alternate"}] },
    { ...track(2), id: "yt:second", albumSlot: { ...albumSlot, position: -1 } },
  ] });
  const response = await call("ben", "POST", "/sync", { playlists: [playlist] });
  assert.equal(response.status, 200);
  const songs = response.body.playlists.find((p: any) => p.id === playlist.id).tracks;
  assert.deepEqual(songs[0].albumSlot, albumSlot);
  assert.equal(songs[0].otherAlbums[0].slot.release,"yt:MPREb_other");
  assert.equal(songs[1].albumSlot, null);
});

test("hidden tracks stay private across legacy edits and clear explicitly", async () => {
  const base = list({ tracks: [] });
  const post = (over: object) => call("ben", "POST", "/sync", { playlists: [{ ...base, ...over }] });
  const read = async (over: object) => {
    const reply = await post(over);
    assert.equal(reply.status, 200);
    return reply.body.playlists.find((p: any) => p.id === base.id);
  };
  const hidden = await read({ excluded: ["yt:1", "yt:1", "yt:2"] });
  assert.deepEqual(hidden.excluded, ["yt:1", "yt:2"]);
  assert.equal(hidden.isPublic, false);
  const legacy = await read({ updatedAt: 1100 });
  assert.equal(legacy.isPublic, false);
  assert.deepEqual(legacy.excluded, hidden.excluded);
  assert.equal((await post({ excluded: ["local:private"] })).status, 400);
  assert.equal((await post({ excluded: Array(501).fill("yt:1") })).status, 400);
  const restored = await read({ updatedAt: 1200, excluded: [] });
  assert.deepEqual(restored.excluded, []);
  assert.equal(restored.isPublic, true);
});

test("legacy playlist edits preserve nested conditions",async()=>{
  const p=list({tracks:[]});
  const groups=[{any:true,conditions:[{field:"GENRE",text:"Jazz"},{text:"Test",exclude:true}]}];
  const send=(sections:unknown[],supportsConditions=true)=>call("ben","POST","/sync",{supportsConditions,playlists:[{...p,sections}]});
  const find=(result:any)=>result.body.playlists.find((row:any)=>row.id===p.id);
  assert.equal((await send([{groups:[{conditions:[]}]}])).status,400);
  assert.equal((await send([{groups:Array(7).fill(groups[0])}])).status,400);
  assert.equal(find(await send([{groups}])).isPublic,false);
  assert.deepEqual(find(await send([],false)).sections,[]);
  assert.deepEqual(find(await call("ben","POST","/sync",{supportsConditions:true})).sections,[{groups}]);
  assert.deepEqual(find(await send([])).sections,[]);
});

test("ordered smart sections survive edits from legacy clients and remain private", async () => {
  const base = list({ tracks: [] });
  const post = (over: object) => call("ben", "POST", "/sync", { playlists: [{ ...base, ...over }] });
  const read = async (over: object) => {
    const response = await post(over);
    assert.equal(response.status, 200);
    return response.body.playlists.find((p: any) => p.id === base.id);
  };
  const sections = [{ name: "Warmup", genre: "Jazz", limit: 2 }, { name: "Rotation", enabled: false, order: "DAILY" }];
  const created = await read({ sections });
  assert.deepEqual(created.sections, sections);
  assert.deepEqual(created.rules, []);
  assert.equal(created.isPublic, false);
  const old = await read({ updatedAt: 1100, name: "Rename", rules: [] });
  assert.deepEqual(old.sections, sections);
  assert.equal(old.name, "Rename");
  assert.equal(old.isPublic, false);
  assert.equal((await post({ sections: Array(13).fill({}) })).status, 400);
  assert.equal((await post({ sections: [{ name: "x".repeat(61) }] })).status, 400);
  const reversed = await read({ updatedAt: 1200, sections: [...sections].reverse() });
  assert.deepEqual(reversed.sections, [...sections].reverse());
  const cleared = await read({ updatedAt: 1300, sections: [] });
  assert.deepEqual(cleared.sections, []);
  assert.equal(cleared.isPublic, true);
});

// This suite must never truncate a configured or remote database.
test("explicit reset empties Stratos and invalidates every token, ordinary migrations preserve accounts", async () => {
  const { pool } = await import("../server/db.ts");
  const { migrate } = await import("../server/migrate.ts");
  const { readFile } = await import("node:fs/promises");
  assert.equal(process.env.STRATOS_TEST_MEMORY, "yes");
  await migrate();
  assert.equal((await call("ben","GET","/me")).status, 200);
  await pool.query(await readFile(new URL("./reset.sql", import.meta.url), "utf8"));
  for (const table of ["user", "account", "session", "verification", "rateLimit", "direct_messages", "reports", "blocks", "follows", "saved_items", "playlists"])
    assert.equal((await pool.query(`select count(*)::int as n from "${table}"`)).rows[0].n, 0, table);
  assert.equal((await call(null, "GET", "/account-version")).body.version, 1);
  const newUser = await call(null, "POST", "/auth/sign-up/username", { username: "ben", password: "another password" });
  assert.equal(newUser.status, 200);
  await pool.query(await readFile(new URL("./reset.sql", import.meta.url), "utf8"));
  assert.equal((await pool.query('select count(*)::int as n from "user"')).rows[0].n, 1);
  for (const who of Object.keys(tokens)) assert.equal((await call(who, "GET", "/me")).status, 401);
});
