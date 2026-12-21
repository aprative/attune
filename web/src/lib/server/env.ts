// Env access is lazy so `next build` never needs real secrets.
export function requireEnv(name: string): string {
  const v = process.env[name];
  if (!v) throw new Error(`${name} is not set`);
  return v;
}

export function githubConfig() {
  return {
    token: requireEnv("GITHUB_TOKEN"),
    repo: requireEnv("GITHUB_REPO"),
    workflow: process.env.GITHUB_WORKFLOW || "process.yml",
    ref: process.env.GITHUB_REF || "main",
  };
}
