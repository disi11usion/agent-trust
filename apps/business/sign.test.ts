import { expect, test } from "bun:test";
import { createPublicKey, generateKeyPairSync, verify } from "node:crypto";
import vector from "../shared/vector.json";
import { subject, signMessage } from "./sign";
test("Java and Bun agree on the owner and exact signed bytes", () => {
  expect(subject("a".repeat(64))).toBe(vector.subject);
  const key = createPublicKey({
    key: Buffer.from(vector.publicKey, "base64"),
    format: "der",
    type: "spki",
  });
  const bytes = Buffer.from(
    "AgentTrust/" + vector.kind + "/v1\n" + vector.text,
  );
  expect(
    verify(null, bytes, key, Buffer.from(vector.envelope.signature, "base64")),
  ).toBe(true);
  const pair = generateKeyPairSync("ed25519");
  const raw = JSON.parse(
    signMessage(pair.privateKey, vector.kind, Buffer.from(vector.text)),
  );
  expect(raw.payload).toBe(vector.envelope.payload);
  expect(
    verify(null, bytes, pair.publicKey, Buffer.from(raw.signature, "base64")),
  ).toBe(true);
});
