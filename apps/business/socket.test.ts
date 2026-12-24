import { test, expect } from "bun:test";
import {
  mkdtempSync,
  writeFileSync,
  readFileSync,
  unlinkSync,
  rmSync,
} from "node:fs";
import { listen } from "../shared/listen";
test("gateway serves HTTP over Unix and protects unrelated files", async () => {
  const dir = mkdtempSync("/tmp/agent-trust-");
  const socket = dir + "/api.sock";
  try {
    writeFileSync(socket, "keep");
    const handler = () => new Response(null, { status: 404 });
    expect(() => listen(handler, 0, socket)).toThrow();
    expect(readFileSync(socket, "utf8")).toBe("keep");
    unlinkSync(socket);
    const server = listen(handler, 0, socket);
    try {
      expect((await fetch("http://localhost/", { unix: socket })).status).toBe(
        404,
      );
    } finally {
      server.stop(true);
    }
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
