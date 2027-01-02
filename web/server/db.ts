import pg from "pg";

export const pool = new pg.Pool({
  connectionString: process.env.DATABASE_URL,
  // Each function instance needs very few connections, and Neon pools them on its side.
  max: Number(process.env.DATABASE_POOL ?? 3),
  idleTimeoutMillis: 10_000,
});

// A pooled connection can be closed by the database while idle. Unhandled, that would end the process.
pool.on("error", (error) => console.error("Idle database connection closed", error.message));

export async function query<T extends pg.QueryResultRow>(sql: string, values: unknown[] = []): Promise<T[]> {
  return (await pool.query<T>(sql, values)).rows;
}
