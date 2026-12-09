import { defineConfig } from "@playwright/test";

// The test runs against the real program: the one that `blade run` left running, or one it starts.
const port = process.env.PORT ?? "9000";
const baseURL = `http://127.0.0.1:${port}`;

export default defineConfig({
  testDir: "./tests",
  timeout: 90_000,
  expect: { timeout: 20_000 },
  reporter: "list",
  use: { baseURL },
  webServer: {
    command: process.platform === "win32" ? "blade.cmd run" : "./blade run",
    cwd: "..",
    url: `${baseURL}/health`,
    reuseExistingServer: true,
    timeout: 300_000, // the first run downloads Postgres
    gracefulShutdown: { signal: "SIGTERM", timeout: 20_000 },
    env: { PORT: port },
  },
});
