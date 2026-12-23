/** A teaching copy of the evidence chain. It runs in the browser on sample text only. */
export const samples = [
  "你同意：最多 500 元",
  "A 家报价 486 元",
  "B 家报价 459 元",
  "比价助手选择 A 家",
  "申请下单 486 元",
];

const bytes = (text: string) => new TextEncoder().encode(text);

export async function chain(records: string[]) {
  const hashes: string[] = [];
  for (const record of records) {
    const digest = await crypto.subtle.digest(
      "SHA-256",
      bytes((hashes.at(-1) ?? "") + "\n" + record),
    );
    hashes.push(
      [...new Uint8Array(digest)]
        .map((b) => b.toString(16).padStart(2, "0"))
        .join(""),
    );
  }
  return hashes;
}

/** Sign the original chain with a throwaway key. Only the verifier leaves this function. */
export async function seal(records: string[]) {
  let algorithm: string | EcdsaParams = "Ed25519";
  let keys: CryptoKeyPair;
  try {
    keys = (await crypto.subtle.generateKey("Ed25519", false, [
      "sign",
      "verify",
    ])) as CryptoKeyPair;
  } catch {
    // Older browsers have no Ed25519. The lesson stays the same with P-256.
    algorithm = { name: "ECDSA", hash: "SHA-256" };
    keys = await crypto.subtle.generateKey(
      { name: "ECDSA", namedCurve: "P-256" },
      false,
      ["sign", "verify"],
    );
  }
  const hashes = await chain(records);
  const signatures = await Promise.all(
    hashes.map((h) => crypto.subtle.sign(algorithm, keys.privateKey, bytes(h))),
  );
  return {
    hashes,
    algorithm: typeof algorithm === "string" ? algorithm : "ECDSA P-256",
    verify: (index: number, hash: string) =>
      crypto.subtle.verify(
        algorithm,
        keys.publicKey,
        signatures[index],
        bytes(hash),
      ),
  };
}
export type Seal = Awaited<ReturnType<typeof seal>>;

/** With recompute, the attacker also replaces every stored hash but cannot sign the new ones. */
export async function inspect(
  original: Seal,
  records: string[],
  recompute: boolean,
) {
  const actual = await chain(records);
  const stored = recompute ? actual : original.hashes;
  return Promise.all(
    stored.map(async (hash, i) => ({
      hash,
      hashValid: hash === actual[i],
      signatureValid: await original.verify(i, hash),
    })),
  );
}
export type Inspection = Awaited<ReturnType<typeof inspect>>;
