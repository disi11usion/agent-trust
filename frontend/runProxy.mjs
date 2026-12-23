// Development only. The one local listener shares a bounded rolling window.
export function runProxy(port) {
  const times = [];
  return async (req, res, next) => {
    if (!req.url?.startsWith("/run/")) return next();
    res.setHeader("Cache-Control", "no-store");
    function finish(status, body) {
      res.statusCode = status;
      res.end(body);
    }
    if (req.url !== "/run/v1/runs") return finish(404);
    if (req.method !== "POST") return finish(405);
    const host = req.headers.host;
    if (
      !["127.0.0.1", "localhost"].some(
        (name) => host === name + ":" + req.socket.localPort,
      ) ||
      req.headers.origin !== "http://" + host
    )
      return finish(403);
    if (req.headers["content-type"] !== "application/json") return finish(415);
    const now = Date.now();
    while (times.length && now - times[0] >= 60000) times.shift();
    if (times.length >= 60) {
      res.setHeader(
        "Retry-After",
        String(Math.ceil((times[0] + 60000 - now) / 1000)),
      );
      return finish(429);
    }
    times.push(now);
    const limit = 16384;
    if (Number(req.headers["content-length"]) > limit) return finish(413);
    try {
      const chunks = [];
      let length = 0;
      for await (const chunk of req) {
        length += chunk.length;
        if (length > limit) return finish(413);
        chunks.push(chunk);
      }
      // Never pass through cookies, caller-selected destinations or redirects.
      const response = await fetch("http://127.0.0.1:" + port + "/v1/runs", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: Buffer.concat(chunks),
        redirect: "error",
        signal: AbortSignal.timeout(5000),
      });
      if (response.status === 200) {
        if ((await response.json()).declared !== true) return finish(502);
        res.setHeader("Content-Type", "application/json");
        return finish(200, '{"declared":true}');
      }
      if (response.status !== 202)
        return finish(response.ok ? 502 : response.status);
      if ((await response.json()).accepted !== true) return finish(502);
      res.setHeader("Content-Type", "application/json");
      return finish(202, '{"accepted":true}');
    } catch {
      return finish(502);
    }
  };
}
