import { lstatSync, unlinkSync, chmodSync } from "node:fs";
export function listen(
  fetch: (req: Request) => Response | Promise<Response>,
  port: number,
  unix?: string,
) {
  const options = { fetch, maxRequestBodySize: 32768, idleTimeout: 15 };
  if (unix && process.env.ALSO_TCP === "1")
    Bun.serve({ ...options, hostname: "0.0.0.0", port });
  if (!unix)
    return Bun.serve({
      ...options,
      hostname: process.env.CONTAINER === "1" ? "0.0.0.0" : "127.0.0.1",
      port,
    });
  const old = lstatSync(unix, { throwIfNoEntry: false });
  if (old && !old.isSocket()) throw new Error("Unexpected gateway path");
  if (old) unlinkSync(unix);
  const server = Bun.serve({ ...options, unix });
  chmodSync(unix, 0o666);
  return server;
}
