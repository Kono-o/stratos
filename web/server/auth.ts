import { betterAuth } from "better-auth";
import { bearer, username } from "better-auth/plugins";
import { pool } from "./db.ts";

const host = process.env.VERCEL_ENV === "production" ? process.env.VERCEL_PROJECT_PRODUCTION_URL : process.env.VERCEL_URL;
export const siteUrl = process.env.SITE_URL ?? (host ? `https://${host}` : "http://localhost:3000");
const resendKey = process.env.RESEND_API_KEY;

export const HANDLE = /^[a-z0-9_]{3,24}$/;
export const RESERVED = new Set(["admin", "stratos", "support", "me", "api", "help", "root", "moderator"]);

export const auth = betterAuth({
  appName: "Stratos",
  baseURL: siteUrl,
  secret: process.env.BETTER_AUTH_SECRET,
  database: pool,
  emailAndPassword: {
    enabled: true,
    minPasswordLength: 8,
    revokeSessionsOnPasswordReset: true,
    ...(resendKey && {
      sendResetPassword: async ({ user, url }: { user: { email: string }; url: string }) => {
        const sent = await fetch("https://api.resend.com/emails", {
          method: "POST",
          headers: { Authorization: `Bearer ${resendKey}`, "Content-Type": "application/json" },
          body: JSON.stringify({
            from: process.env.RESEND_FROM,
            to: user.email,
            subject: "Reset your Stratos password",
            text: `Choose a new password: ${url}\n\nIf you didn't ask for this, you can ignore it.`,
          }),
        });
        if (!sent.ok) console.error("Password reset email failed", sent.status);
      },
    }),
  },
  user: { additionalFields: { bio: { type: "string", required: false, defaultValue: "", input: false } } },
  session: { expiresIn: 60 * 60 * 24 * 90, updateAge: 60 * 60 * 24 },
  rateLimit: { enabled: true, storage: "database", window: 60, max: 60 },
  advanced: { ipAddress: { ipAddressHeaders: ["x-vercel-forwarded-for", "x-forwarded-for"] } },
  plugins: [
    username({
      minUsernameLength: 3,
      maxUsernameLength: 24,
      usernameValidator: (name) => HANDLE.test(name.toLowerCase()) && !RESERVED.has(name.toLowerCase()),
    }),
    // The app sends its session as a bearer token instead of a cookie.
    bearer(),
  ],
});
