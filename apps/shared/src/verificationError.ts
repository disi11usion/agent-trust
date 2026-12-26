const unavailable = new Map([
  ["DATABASE_UNAVAILABLE", "数据库暂不可用"],
  ["TRANSACTION_UNAVAILABLE", "数据库事务未完成，服务暂不可用"],
  ["QUERY_TIMEOUT_UNAVAILABLE", "查询超时，服务暂不可用"],
  ["ANCHOR_UNAVAILABLE", "外部锚点暂不可用"],
]);
const checks = new Map([
  ["MISSING", "缺少必要证据"],
  ["DIGEST", "事件摘要不一致"],
  ["HEAD", "链头不一致"],
  ["SIGNATURE", "链头签名无效"],
  ["ORIGINAL", "签名原件核对失败"],
  ["BINDING", "证据关联核对失败"],
  ["ANCHOR", "历史与锚点不一致"],
]);

export async function verificationError(response: Response) {
  const data = await response.json().catch(() => null);
  if (response.status === 503) {
    const reason = unavailable.get(data?.reason) ?? "证据链平台暂不可用";
    return Error(reason + "，未完成核验。请稍后重试。");
  }
  const position =
    Number.isSafeInteger(data?.eventNo) && data.eventNo > 0
      ? "第 " + data.eventNo + " 条事件，"
      : "";
  return Error(
    "证据复验失败，" +
      position +
      (checks.get(data?.check) ?? "请勿执行") +
      "。",
  );
}
