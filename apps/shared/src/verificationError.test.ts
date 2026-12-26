import { expect, it } from "vitest";
import { verificationError } from "./verificationError";
it("distinguishes missing evidence and unavailable checks without echoing details", async () => {
  for (const [status, reason, label] of [
    [422, "UNTRUSTED_EVIDENCE", "第 3 条事件，缺少必要证据"],
    [503, "TRANSACTION_UNAVAILABLE", "事务未完成"],
    [503, "ANCHOR_UNAVAILABLE", "外部锚点暂不可用"],
    [503, "secret", "未完成核验"],
  ] as const) {
    const error = await verificationError(
      Response.json(
        { reason, check: "MISSING", eventNo: 3, detail: "secret" },
        { status },
      ),
    );
    expect(error.message).toContain(label);
    expect(error.message).not.toContain("secret");
    if (status === 503) expect(error.message).not.toContain("复验失败");
  }
});
