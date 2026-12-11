import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";
import { mockApi } from "./dev/mock-api";

/**
 * `npm run dev`: the page with a fake server (dev/mock-api.ts), every state reachable with `?state=`.
 * `npm run dev -- --mode server`: the page against a real server, `/api` proxied to VENUS_API
 * (default http://localhost:8080). The dashboard only reads; sign-in is its one POST.
 */
export default defineConfig(({ mode }) => ({
  plugins: [react(), ...(mode === "server" ? [] : [mockApi()])],
  server: {
    proxy:
      mode === "server"
        ? { "/api": { target: process.env.VENUS_API ?? "http://localhost:8080", changeOrigin: true } }
        : undefined,
  },
  build: { target: "es2022", sourcemap: false },
  test: { environment: "node", include: ["src/**/*.test.ts"] },
}));
