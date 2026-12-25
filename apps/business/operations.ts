import { z } from "zod";
import { signMessage } from "./sign";
import { platform, unavailable, type Send } from "../shared/query";
import type { Config } from "./app";
const originalRequest = z
  .string()
  .refine((s) => s.trim().length > 0 && [...s].length <= 2000);
const version = z.int().positive();
const hash = z.string().regex(/^[a-f0-9]{64}$/);
export function operation(path: string, input: unknown, config: Config) {
  if (path === "tasks") {
    const data = z
      .strictObject({ originalRequest, entryAgent: z.string().optional() })
      .parse(input);
    return [
      "requests",
      "task-request",
      {
        ...data,
        taskId: crypto.randomUUID(),
        create: true,
        entryAgent: data.entryAgent ?? config.entry,
      },
    ] as const;
  }
  const [group, taskId, action, ...extra] = path.split("/");
  if (extra.length || !z.uuid().safeParse(taskId).success) return;
  if (group === "events" && action === "confirm")
    return [
      "executions",
      "execution-confirmation",
      {
        requestId: taskId,
        ...z.strictObject({ requestHash: hash }).parse(input),
      },
    ] as const;
  if (group !== "tasks") return;
  switch (action) {
    case "requests":
      return [
        "requests",
        "task-request",
        {
          taskId,
          create: false,
          entryAgent: null,
          ...z.strictObject({ originalRequest }).parse(input),
        },
      ] as const;
    case "declaration-mandate":
      z.strictObject({}).parse(input);
      return ["renewals", "mandate-renewal", { taskId }] as const;
    case "confirm":
      return [
        "grants",
        "grant-confirmation",
        {
          taskId,
          runner: config.agent,
          ...z
            .strictObject({
              version,
              declarationDigest: hash,
              fixture: z.string().max(64).default(""),
            })
            .parse(input),
        },
      ] as const;
    case "revoke":
      return [
        "revocations",
        "grant-revocation",
        { taskId, ...z.strictObject({ version }).parse(input) },
      ] as const;
  }
}
export async function submit(
  config: Config,
  op: NonNullable<ReturnType<typeof operation>>,
  subject: string,
  send: Send,
) {
  const [route, kind, data] = op;
  const body = signMessage(
    config.key,
    kind,
    Buffer.from(
      JSON.stringify({
        clientVersion: 1,
        messageId: crypto.randomUUID(),
        subject,
        issuedAt: Date.now(),
        ...data,
      }),
    ),
  );
  for (let i = 0; i < 2; i++) {
    try {
      return await platform(
        await send(config.intake + "/v1/client/" + route, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body,
          redirect: "error",
          signal: AbortSignal.timeout(10000),
        }),
      );
    } catch (error) {
      if (!(error instanceof Error && error.name === "TimeoutError")) break;
    }
  }
  return unavailable();
}
