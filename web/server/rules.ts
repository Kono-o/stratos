import {z} from "zod";
const text=(max:number)=>z.string().max(max);
const condition=z.strictObject({
  field:z.enum(["ARTIST","ALBUM","GENRE","TITLE","MOOD","TAG"]).optional(),
  text:z.string().max(100).refine(v=>v.trim().length>0),
  exclude:z.boolean().optional()
});
export const rule = z.strictObject({
  groups:z.array(z.strictObject({conditions:z.array(condition).min(1).max(8),any:z.boolean().optional()})).max(6).optional(),
  anyGroup:z.boolean().optional(),
  name: text(60).optional(), enabled: z.boolean().optional(),
  artist: text(100).optional(), album: text(100).optional(), genre: text(100).optional(),
  fromYear: z.int().min(1500).max(2099).optional(), toYear: z.int().min(1500).max(2099).optional(),
  liked: z.boolean().optional(), imported: z.boolean().optional(), offline: z.boolean().optional(),
  order: z.enum(["TITLE", "NEWEST", "MOST_PLAYED", "LEAST_PLAYED", "RECENT", "LONGEST_AGO", "DAILY"]).optional(),
  mood: text(100).optional(), minBpm: z.int().min(1).max(500).optional(), maxBpm: z.int().min(1).max(500).optional(),
  minPlays: z.int().min(0).max(999999).optional(), maxPlays: z.int().min(0).max(999999).optional(),
  minutes: z.int().min(1).max(1440).optional(),
  playedWithinDays: z.int().min(1).max(3650).optional(),
  restDays: z.int().min(1).max(3650).optional(),
  skipRestDays: z.int().min(1).max(3650).optional(),
  limit: z.int().min(1).max(500).optional(),
}).refine(r => (r.fromYear ?? 1500) <= (r.toYear ?? 2099), "Invalid release year range")
  .refine(r => (r.minBpm ?? 1) <= (r.maxBpm ?? 500), "Invalid tempo range")
  .refine(r => (r.minPlays ?? 0) <= (r.maxPlays ?? 999999), "Invalid play count range")
  .refine(r => r.playedWithinDays === undefined || (r.maxPlays !== 0 && (r.restDays ?? 0) < r.playedWithinDays),
    "Recent plays must be possible outside the rest period");
