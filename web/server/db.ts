import pg from "pg";

export const pool = new pg.Pool({
  connectionString: process.env.DATABASE_URL,
  // Each function instance needs very few connections, and Neon pools them on its side.
  max: Number(process.env.DATABASE_POOL ?? 3),
  idleTimeoutMillis: 10_000,
});

export async function query<T extends pg.QueryResultRow>(sql: string, values: unknown[] = []): Promise<T[]> {
  return (await pool.query<T>(sql, values)).rows;
}
