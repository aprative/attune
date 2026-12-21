import { fileURLToPath } from "node:url";
import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    alias: { "@": fileURLToPath(new URL("./src", import.meta.url)) },
  },
  test: {
    environment: "node",
    include: ["tests/**/*.test.ts"],
    testTimeout: 30000,
    hookTimeout: 60000,
    env: {
      SESSION_SECRET: "test-session-secret-that-is-long-enough-123",
      PROCESSOR_TOKEN: "test-processor-token",
      GITHUB_TOKEN: "test-github-token",
      GITHUB_REPO: "owner/attune",
      GITHUB_WORKFLOW: "process.yml",
      GITHUB_REF: "main",
    },
  },
});
