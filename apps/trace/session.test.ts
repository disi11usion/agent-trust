import { expect, test } from "bun:test";
import { traceApp } from "./app";
const origin = "https://app.example.org";
const app = traceApp({ origin, demo: true, port: 8080, token: "", query: "" });
const id = crypto.randomUUID(),
  subject = "e".repeat(64);
const submit = (
  source?: string,
  body = "subject=" + subject + "&task=" + id + "&event=" + id,
) =>
  app.request("/trace-api/session", {
    method: "POST",
    headers: {
      "X-Demo-Client": "local",
      "Content-Type": "application/x-www-form-urlencoded",
      ...(source === undefined ? {} : { Origin: source }),
    },
    body,
  });
test("only the exact business origin may post one viewer and UUIDs", async () => {
  for (const source of [
    undefined,
    "",
    "null",
    origin + "/",
    "https://other.example.org",
  ])
    expect((await submit(source)).status).toBe(403);
  for (const suffix of [
    "&next=/",
    "&task=//host",
    "&subject=" + subject,
    "&event=/<",
    "&task=",
  ])
    expect((await submit(origin, "subject=" + subject + suffix)).status).toBe(
      400,
    );
  const res = await submit(origin);
  expect(res.status).toBe(303);
  expect(res.headers.get("location")).toBe("/" + id + "?event=" + id);
  const cookie = res.headers.get("set-cookie");
  for (const part of [
    "agent_trust_viewer=" + subject,
    "Path=/trace-api",
    "HttpOnly",
    "Secure",
    "SameSite=Strict",
  ])
    expect(cookie).toContain(part);
  expect(cookie).not.toContain("Domain");
});

test("viewer session is form-only and never redirects invalid input", async () => {
  for (const body of [
    "",
    "subject=xyz",
    "subject=" + subject + "&event=" + id + "&event=" + id,
    "subject=" + subject + "&url=https://invalid.example",
  ]) {
    const res = await submit(origin, body);
    expect(res.status).toBe(400);
    expect(res.headers.has("set-cookie")).toBe(false);
    expect(res.headers.has("location")).toBe(false);
  }
  const path = "/trace-api/session";
  const headers = {
    Origin: origin,
    "X-Demo-Client": "form",
    "Content-Type": "application/json",
  };
  expect(
    (await app.request(path, { method: "POST", headers, body: "{}" })).status,
  ).toBe(415);
  expect((await app.request(path, { headers })).status).toBe(405);
  expect((await submit(origin, "x".repeat(513))).status).toBe(413);
  const eventOnly = await submit(origin, "subject=" + subject + "&event=" + id);
  expect(eventOnly.headers.get("location")).toBe("/?event=" + id);
  expect(eventOnly.headers.get("cache-control")).toContain("no-store");
});
