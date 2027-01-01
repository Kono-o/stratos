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
    console.log("Database is up to date.");
    process.exit(0);
  }
}
