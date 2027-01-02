import {rule} from "./rules.ts";
import { z } from "zod";
import { HTTPException } from "hono/http-exception";
import { reachable } from "./account.ts";
import { query } from "./db.ts";

const video = z.string().regex(/^yt:[\w-]{11}$/);
const song = z.strictObject({ id: video, title:z.string().trim().min(1).max(400), artist:z.string().max(400),
  genre:z.string().max(100).optional(),decade:z.int().min(1000).max(2090).multipleOf(10).optional(),
  durationMs:z.int().min(0).max(604800000).default(0) });
export const createRoom = z.strictObject({ name:z.string().trim().min(1).max(60),
  kind:z.enum(["playlist","party","blend","device"]), guest:z.string().max(60).default(""), editor:z.boolean().default(true) });
const profile=z.array(z.strictObject({
  category:z.enum(["Artist","Genre","Era"]),label:z.string().trim().min(1).max(100),percent:z.int().min(1).max(100)
})).min(1).max(15).refine(values=>new Set(values.map(v=>v.category+"|"+v.label.toLowerCase())).size===values.length &&
  ["Artist","Genre","Era"].every(kind=>values.filter(v=>v.category===kind).length<=5));
type Profile=z.infer<typeof profile>;
export const editRoom = z.strictObject({
  revision:z.int().positive(), member:z.string().trim().max(60).optional(),action:z.enum(["offerHost","cancelHost","acceptHost","invite","revoke","accept","close","taste","forgetTaste","rules","replace","link","unlink","append","remove","up","vote","undo","picks","play","pause","editor","listener"]),
  profile:profile.optional(),sections:z.array(rule).max(12).optional(),
  tracks:z.array(song).min(1).max(200).optional(), id:video.optional(), position:z.int().min(0).max(604800000).default(0)
}).refine(e=>e.action==="replace" || (e.tracks?.length??0)<=50);
type Song = z.infer<typeof song>;
type State = Omit<z.infer<typeof createRoom>,"guest"> & {
  hostTaste?:Profile,guestTaste?:Profile,
  sections?:z.infer<typeof rule>[], links?:string[], previousLinks?:string[], hostOffer?:string, scores?:number[],
  members?:Record<string,{handle:string,accepted:boolean,editor:boolean}>,
  accepted:boolean, tracks:Song[], previous?:Song[], own:Song[], other:Song[], votes:Record<string,string[]>,
  current:string, position:number, playing:boolean, started:number, history:string[]
};
type Room = {viewer:string,id:string, revision:number, owner_id:string, owner:string, guest:string|null, mine:boolean, state:State};
const visible = `from listening_rooms r join "user" a on a.id=r.owner_id left join "user" b on b.id=r.guest_id
 where (r.owner_id=$1 or r.guest_id=$1 or (r.state->'members') ? $1)
 and (r.owner_id=$1 or not exists (select 1 from blocks where
   (blocker=$1 and (blocked=r.owner_id or r.state->'members' ? blocked)) or
   (blocked=$1 and (blocker=r.owner_id or r.state->'members' ? blocker)))) and not exists
 (select 1 from blocks where (blocker=r.owner_id and blocked=r.guest_id) or (blocker=r.guest_id and blocked=r.owner_id))`;
const fields = '$1::text as viewer,r.owner_id,r.id,r.revision,a.username as owner,b.username as guest,r.owner_id=$1 as mine';
// Advance from server time, so an idle host and late joins see the same song.
function timeline(s:State) {
  let index=s.tracks.findIndex(t=>t.id===s.current);
  let position=s.position+(s.playing ? Math.max(0,Date.now()-s.started) : 0);
  if(index<0) return {current:"",position:0,playing:false};
  while(s.playing && s.tracks[index].durationMs>0 && position>=s.tracks[index].durationMs){
    if(index===s.tracks.length-1) return {current:s.tracks[index].id,position:s.tracks[index].durationMs,playing:false};
    position-=s.tracks[index++].durationMs;
  }
  return {current:s.tracks[index].id,position,playing:s.playing};
}
function view(room:Room, summary=false) {
  const {id,revision,owner,guest,mine,state:s}=room;
  const base={id,revision,owner,guest,mine,name:s.name,kind:s.kind,accepted:s.accepted,editor:s.editor};
  if(s.members) {
    const members=Object.values(s.members);
    base.guest=mine ? members[0]?.handle ?? null : null;
    base.accepted=mine ? members.some(m=>m.accepted) : s.members[room.viewer]?.accepted===true;
    base.editor=mine || s.members[room.viewer]?.editor===true;
  }
  if(summary || !base.accepted && !mine) return base;
  const overlap=s.own.filter(t=>s.other.some(x=>x.id===t.id)).length;
  const offered=s.hostOffer && s.members?.[s.hostOffer]?.accepted;
  function intersection<T>(labels:(song:Song)=>T|undefined) {
    if(s.kind!=="blend" || !s.tracks.length) return [];
    const own = new Set(s.own.map(labels));
    return [...new Set(s.other.map(labels).filter(value=>value!==undefined && value!=="" && own.has(value)))];
  }
  const sharedArtists=intersection(t=>t.artist.trim().toLowerCase());
  const sharedGenres=intersection(t=>t.genre?.trim().toLowerCase());
  const sharedDecades=intersection(t=>t.decade);
  const yours=mine?s.hostTaste:s.guestTaste;
  const peer=mine?s.guestTaste:s.hostTaste;
  return {...base,yourTaste:yours??[],peerTaste:yours && peer?peer:[],hostOffer:offered && mine?s.members![s.hostOffer!].handle:null,
    canAcceptHost:!!offered && s.hostOffer===room.viewer,sharedArtists,sharedGenres,sharedDecades,scores:s.scores??[],members:Object.values(s.members??{}).filter(m=>mine||m.accepted),tracks:s.tracks,sections:s.sections??[],links:s.links??[],history:s.history,undo:!!s.previous,...timeline(s),
    votes:Object.fromEntries(Object.entries(s.votes).map(([k,v])=>[k,v.length])),
    compatibility:s.own.length && s.other.length ? Math.round(100*overlap/s.tracks.length) : -1};
}
// Only return shared rules for requested rooms still visible to this accepted member.
export async function watchedRules(uid:string,ids:string[]) {
  if(!ids.length) return [];
  return query<{id:string,sections:z.infer<typeof rule>[]}>(
    `select r.id,coalesce(r.state->'sections','[]'::jsonb) as sections ${visible}
       and r.id=any($2::uuid[]) and r.state->>'kind'='playlist'
       and (r.owner_id=$1 or r.state->'members'->$1->>'accepted'='true'
           or (r.guest_id=$1 and not (r.state ? 'members') and r.state->>'accepted'='true'))`,[uid,ids]);
}
export async function roomList(uid:string) {
  // A list refresh needs no track metadata, voting details or prior revisions.
  const rows=await query<Room>(`select ${fields},jsonb_build_object(
    'members',r.state->'members','name',r.state->'name','kind',r.state->'kind','accepted',r.state->'accepted','editor',r.state->'editor'
  ) as state ${visible} order by r.changed_at desc limit 100`,[uid]);
  return rows.map(r=>view(r,true));
}
export async function roomFor(uid:string,id:string) {
  if(!z.uuid().safeParse(id).success) throw new HTTPException(404);
  const [r]=await query<Room>(`select ${fields},r.state ${visible} and r.id=$2`,[uid,id]);
  if(!r) throw new HTTPException(404,{message:"Room unavailable"});
  return r;
}
export async function openRoom(uid:string,peer:string|null,input:z.infer<typeof createRoom>) {
  if(peer===uid || (input.kind==="device") !== (peer===null)) throw new HTTPException(400,{message:"Choose another listener"});
  const state:State={kind:input.kind,name:input.name,editor:input.editor,accepted:!peer,tracks:[],own:[],other:[],votes:{},
    current:"",position:0,playing:false,started:0,history:[]};
  if(peer && (state.kind==="party" || state.kind==="playlist")){
    state.members={[peer]:{handle:input.guest.toLowerCase(),accepted:false,editor:input.editor}};
    peer=null;
  }
  const id=crypto.randomUUID();
  const rows=await query(`insert into listening_rooms(id,owner_id,guest_id,state)
    select $1,$2,$3,$4 where (select count(*) from listening_rooms where owner_id=$2)<40 returning id`,[id,uid,peer,JSON.stringify(state)]);
  if(!rows.length) throw new HTTPException(429,{message:"Close an old room first"});
  return view(await roomFor(uid,id));
}
export async function updateRoom(uid:string,id:string,e:z.infer<typeof editRoom>) {
  const r=await roomFor(uid,id);
  const s=r.state;
  const conflict=()=>new HTTPException(409,{message:"The queue changed. Refresh and retry."});
  const deny=()=>new HTTPException(403,{message:"Action not allowed"});
  const invalid=()=>new HTTPException(400,{message:"Invalid queue change"});
  if(r.revision!==e.revision) throw conflict();
  const write=async (close=false)=>{
    const rows=await query((close?'delete from listening_rooms':'update listening_rooms set revision=revision+1,changed_at=now(),state=$3')+
      ` where id=$1 and revision=$2 and not exists
      (select 1 from blocks where (blocker=owner_id and blocked=guest_id)
        or (blocker=guest_id and blocked=owner_id)) returning id`,close?[id,r.revision]:[id,r.revision,JSON.stringify(s)]);
    if(!rows.length) throw conflict();
  };
  const members=s.members;
  const member=members?.[uid];
  const actor=r.mine?r.owner:member?.handle??r.guest;
  const removeMember=(key:string)=>{
    if(s.hostOffer===key) delete s.hostOffer;
    delete members![key];
    for(const votes of Object.values(s.votes)){
      const index=votes.indexOf(key);
      if(index>=0) votes.splice(index,1);
    }
  };
  if(e.action==="close"){
    if(members && !r.mine) {removeMember(uid);await write();}
    else await write(true);
    return {closed:true};
  }
  if(!r.mine && !(member?.accepted??s.accepted) && e.action!=="accept") throw deny();
  Object.assign(s,timeline(s),{started:Date.now()});
  const index=s.tracks.findIndex(t=>t.id===e.id);
  const role=uid;
  let detail:string=e.action;
  switch(e.action) {
    case "taste":
    case "forgetTaste": {
      if(s.kind!=="blend" || !s.accepted) throw deny();
      const key=r.mine?"hostTaste":"guestTaste";
      if(e.action==="forgetTaste") {delete s[key];detail="withdrew taste profile";}
      else {
        if(!e.profile) throw invalid();
        s[key]=e.profile;
        detail="shared a taste profile";
      }
      break;
    }
    case "rules": {
      if(s.kind!=="playlist" || (!r.mine && !(member?.editor??s.editor))) throw deny();
      if(!e.sections) throw invalid();
      s.sections=e.sections;
      detail=e.sections.length?"shared "+e.sections.length+" smart sections":"cleared shared rules";
      break;
    }
    case "offerHost": {
      if(!r.mine || !members || s.kind!=="party") throw deny();
      const key=Object.keys(members).find(k=>members[k].accepted && members[k].handle===e.member);
      if(!key) throw invalid();
      s.hostOffer=key;
      break;
    }
    case "cancelHost":
      if(!s.hostOffer || (!r.mine && uid!==s.hostOffer)) throw deny();
      delete s.hostOffer;
      break;
    case "acceptHost": {
      if(r.mine || s.kind!=="party" || !members || !member?.accepted || s.hostOffer!==uid) throw deny();
      delete s.hostOffer;
      delete members[uid];
      members[r.owner_id]={handle:r.owner,accepted:true,editor:true};
      s.history=[actor+" · took over from @"+r.owner,...s.history].slice(0,20);
      // Move membership and ownership in one revision. Preserve votes and playback position.
      const rows=await query(`update listening_rooms set owner_id=$1,state=$2,revision=revision+1,changed_at=now()
        where id=$3 and revision=$4 and owner_id=$5 and (select count(*) from listening_rooms where owner_id=$1)<40
        returning id`,[uid,JSON.stringify(s),id,r.revision,r.owner_id]);
      if(!rows.length) throw conflict();
      return view(await roomFor(uid,id));
    }
    case "invite": {
      if(!r.mine || !members || !e.member || Object.keys(members).length>=24) throw deny();
      const [person]=await query<{id:string,username:string}>(`select id, username from "user" u
        where u.username=$1 and not exists(select 1 from blocks where
          (blocker=u.id and blocked=any($2::text[])) or (blocked=u.id and blocker=any($2::text[])))`,
          [e.member.toLowerCase(),[uid,...Object.keys(members)]]);
      if(!person || person.id===uid || members[person.id]) throw invalid();
      await reachable(uid,person.id,"invites");
      members[person.id]={handle:person.username,accepted:false,editor:false};
      break;
    }
    case "accept":
      if(r.mine || (member?.accepted??s.accepted)) throw deny();
      if(member) member.accepted=true;
      else s.accepted=true;
      break;
    case "revoke": case "editor": case "listener": {
      if(!r.mine || !members) throw deny();
      const ids=Object.keys(members);
      const key=e.member?ids.find(k=>members[k].handle===e.member):ids.length===1?ids[0]:null;
      if(!key) throw invalid();
      if(e.action==="revoke") removeMember(key);
      else members[key].editor=e.action==="editor";
      break;
    }
    case "play": case "pause":
      if(!r.mine || !["party","device"].includes(s.kind)) throw deny();
      if(index<0) throw invalid();
      s.position=e.action==="pause" && s.playing ? s.position : e.position;
      if(e.action==="play") s.current=e.id!;
      s.playing=e.action==="play";s.started=Date.now();break;
    case "vote": {
      if(index<0 || s.kind!=="party") throw invalid();
      const v=s.votes[e.id!]??[];
      s.votes[e.id!]=v.includes(role)?v.filter(x=>x!==role):[...v,role];break;
    }
    case "picks": {
      if(!s.accepted || s.kind!=="blend" || !e.tracks) throw deny();
      const picks=Array.from(new Map(e.tracks.map(t=>[t.id,t])).values());
      if(r.mine) s.own=picks;else s.other=picks;
      const mix=new Map<string,Song>();
      if(s.own.length && s.other.length) for(let i=0;i<Math.max(s.own.length,s.other.length);i++)
        for(const t of [s.own[i],s.other[i]]) if(t) mix.set(t.id,t);
      s.tracks=[...mix.values()];
      if(mix.size) {
        const score=Math.round(100*(s.own.length+s.other.length-mix.size)/mix.size);
        s.scores=[...(s.scores??[]),score].slice(-12);
      }
      break;
    }
    default: {
      if(s.kind==="blend" || !r.mine && !(member?.editor??s.editor)) throw deny();
      if(e.action==="undo"){
        if(!r.mine || !s.previous) throw deny();
        s.tracks=s.previous;delete s.previous;
        s.links=s.previousLinks??[];delete s.previousLinks;
      } else {
        s.previous=s.tracks.slice();
        // A link is the ID immediately before a protected boundary in this queue.
        const links=new Set(s.links);
        s.previousLinks=[...links];
        const start=(i:number)=>{while(i>0 && links.has(s.tracks[i-1].id)) i--;return i};
        const first=start(index);
        let end=index;
        while(end>=0 && end<s.tracks.length-1 && links.has(s.tracks[end].id)) end++;
        if(e.action==="replace"){
          if(s.kind!=="playlist" || !e.tracks || new Set(e.tracks.map(t=>t.id)).size!==e.tracks.length) throw invalid();
          const next=new Map(e.tracks.map((t,i)=>[t.id,i]));
          for(const [i,t] of s.tracks.entries()) if(links.has(t.id)){
            const a=next.get(t.id), b=next.get(s.tracks[i+1].id);
            if(a===undefined && b===undefined) links.delete(t.id);
            else if(a===undefined || b!==a+1) throw new HTTPException(409,{message:"Keep linked songs together or unlink them first."});
          }
          s.tracks=e.tracks;
          detail="published "+s.tracks.length+" songs";
        } else if((e.action==="link" || e.action==="unlink") && index>=0 && index+1<s.tracks.length){
          const key=s.tracks[index].id;
          if(e.action==="link") links.add(key); else links.delete(key);
          detail=(e.action==="link"?"linked ":"unlinked ")+s.tracks[index].title.slice(0,80)+" → "+s.tracks[index+1].title.slice(0,80);
        } else if(e.action==="append"){
          if(!e.tracks) throw invalid();
          for(const t of e.tracks) if(!s.tracks.some(x=>x.id===t.id)) s.tracks.push(t);
          if(s.tracks.length>200) throw invalid();
          detail="added "+(s.tracks.length-s.previous.length)+" · "+e.tracks[0].title.slice(0,80);
        } else if((e.action==="remove" || e.action==="up") && index>=0){
          if(e.action==="up" && !first) throw invalid();
          const block=s.tracks.splice(first,end-first+1);
          if(e.action==="remove") for(const t of block) links.delete(t.id);
          else s.tracks.splice(start(first-1),0,...block);
          detail=(e.action==="remove"?"removed ":"moved up ")+block[0].title.slice(0,80)+(block.length>1?" + "+(block.length-1):"");
        } else throw invalid();
        s.links=[...links];
      }
      if(!s.tracks.some(t=>t.id===s.current)){s.playing=false;s.current="";s.position=0;}
      for(const k of Object.keys(s.votes)) if(!s.tracks.some(t=>t.id===k)) delete s.votes[k];
    }
  }
  s.history=["v"+(r.revision+1)+" · "+actor+" · "+detail,...s.history].slice(0,20);
  await write();
  return view({...r,revision:r.revision+1});
}
export {view as roomView};
