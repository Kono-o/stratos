import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { getMigrations } from "better-auth/db/migration";

export async function migrate() {
  const { auth } = await import("./auth.ts");
  const { pool } = await import("./db.ts");
  const { runMigrations } = await getMigrations(auth.options);
  await runMigrations();
  await pool.query(await readFile(new URL("./schema.sql", import.meta.url), "utf8"));
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  if (!process.env.DATABASE_URL) {
    console.log("DATABASE_URL isn't set, so the database wasn't updated.");
  } else {
    await migrate();
    const env = process.env;
    if (env.VERCEL_ENV === "production" && env.VERCEL_PROJECT_PRODUCTION_URL === "stratos-player.vercel.app"
        && env.VERCEL_GIT_REPO_OWNER?.toLowerCase() === "kono-o" && env.VERCEL_GIT_REPO_SLUG === "stratos"
        && env.VERCEL_GIT_COMMIT_REF === "main" && env.VERCEL_GIT_COMMIT_MESSAGE?.trim() === "Cut over Stratos production to username accounts and private messages") {
      const { pool } = await import("./db.ts");
      await pool.query(await readFile(new URL("./reset.sql", import.meta.url), "utf8"));
    }
    console.log("Database is up to date.");
    process.exit(0);
  }
}
