import { createHash, createPublicKey, sign, type KeyObject } from "node:crypto";
const hash = (bytes: Buffer) =>
  createHash("sha256").update(bytes).digest("hex");
function length(n: number) {
  const bytes = Buffer.alloc(4);
  bytes.writeUInt32BE(n);
  return bytes;
}
// Preserve Canonical.hash's type tags and big-endian lengths for existing owners.
export function subject(token: string) {
  if (!/^[a-f0-9]{64}$/.test(token)) throw new TypeError("Invalid session");
  const label = Buffer.from("AgentTrust/1/owner");
  return hash(
    Buffer.concat([
      Buffer.of(1),
      length(label.length),
      label,
      Buffer.of(8),
      length(1),
      Buffer.of(1),
      length(token.length),
      Buffer.from(token),
    ]),
  );
}
export function signMessage(key: KeyObject, kind: string, body: Buffer) {
  if (key.asymmetricKeyType !== "ed25519")
    throw new TypeError("Expected Ed25519");
  const keyId = hash(
    createPublicKey(key).export({ format: "der", type: "spki" }),
  );
  const bytes = Buffer.concat([
    Buffer.from("AgentTrust/" + kind + "/v1\n"),
    body,
  ]);
  return JSON.stringify({
    payload: body.toString("base64"),
    keyId,
    signature: sign(null, bytes, key).toString("base64"),
  });
}
