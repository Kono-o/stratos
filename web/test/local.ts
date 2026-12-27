import { PGlite } from "@electric-sql/pglite";
import { PGLiteSocketServer } from "@electric-sql/pglite-socket";

export async function startLocal() {
  if (!process.env.DATABASE_URL) {
    const server = new PGLiteSocketServer({ db: await PGlite.create(), port: 0, host: "127.0.0.1" });
    await server.start();
    process.env.DATABASE_URL = `postgres://postgres:postgres@${server.getServerConn()}/postgres`;
    // PGlite serves one connection at a time.
    process.env.DATABASE_POOL = "1";
  }
  process.env.BETTER_AUTH_SECRET ??= "local-development-secret-not-for-production";
  const { migrate } = await import("../server/migrate.ts");
  await migrate();
  await migrate(); // Deploys run this every time, so it has to be repeatable.
  return (await import("../server/app.ts")).app;
}
