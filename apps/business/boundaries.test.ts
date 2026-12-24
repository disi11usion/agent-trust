import { test, expect } from "bun:test";
import { readFileSync } from "node:fs";
test("only configured query, intake and run clients may send network requests", () => {
  const files = new Bun.Glob("{business,shared,trace}/**/*.{ts,tsx}");
  for (const path of files.scanSync({ cwd: process.cwd(), onlyFiles: true })) {
    if (
      path.includes("node_modules") ||
      path.endsWith(".test.ts") ||
      path.endsWith(".test.tsx")
    )
      continue;
    const code = readFileSync(path, "utf8");
    expect(code).not.toMatch(
      /(?:AGENT_TRUST_DB|DATABASE_URL|platform\.pk8|jdbc:|postgres:|node:(?:net|http|https|child_process)|Bun\.(?:SQL|connect|spawn))/,
    );
    if (!path.startsWith("business/"))
      expect(code).not.toMatch(
        /BUSINESS_KEY|createPrivateKey|INTAKE_URL|RUN_URL/,
      );
    if (!path.includes("/src/") && /\b(?:fetch|send)\(/.test(code))
      expect([
        "business/app.ts",
        "business/operations.ts",
        "shared/query.ts",
      ]).toContain(path);
  }
  const pkg = JSON.stringify(manifests());
  expect(pkg).not.toMatch(/"pg"|postgres|mysql|sqlite|prisma|drizzle/);
});
function manifests() {
  return [
    "trace/package.json",
    "package.json",
    "business/package.json",
    "shared/package.json",
  ].map((p) => JSON.parse(readFileSync(p, "utf8")));
}
