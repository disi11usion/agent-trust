import { Button } from "@heroui/react";
import { useEffect, useState } from "react";
import { inspect, samples, seal, type Inspection, type Seal } from "./chain";

function explain(rows: Inspection) {
  const hash = rows.findIndex((r) => !r.hashValid) + 1;
  if (hash)
    return `从记录 ${hash} 起，重算的摘要和存储值不符。签名仍然有效，因为它签的是原来的摘要，所以两项都要查。`;
  const signature = rows.findIndex((r) => !r.signatureValid) + 1;
  if (signature)
    return `摘要全部对上了，但从记录 ${signature} 起验签失败。攻击者没有证据链平台的私钥，签不出新的摘要。`;
  return "摘要和签名都通过。";
}

export function Proof() {
  const [records, setRecords] = useState(samples);
  const [recompute, setRecompute] = useState(false);
  const [original, setOriginal] = useState<Seal>();
  const [rows, setRows] = useState<Inspection>();
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    seal(samples).then(setOriginal, () => setFailed(true));
  }, []);
  useEffect(() => {
    if (!original) return;
    // A slower check of older text must not replace the latest result.
    let current = true;
    void inspect(original, records, recompute).then((next) => {
      if (current) setRows(next);
    });
    return () => {
      current = false;
    };
  }, [original, records, recompute]);
  function tamper(attack: boolean) {
    setRecompute(attack);
    setRecords(records.with(2, "B 家报价 499 元"));
  }
  const broken = rows?.some((r) => !r.hashValid || !r.signatureValid);
  return (
    <div className="site-wrap page">
      <h1 tabIndex={-1}>篡改一条记录试试</h1>
      <p className="muted">
        攻击者拿到了数据库写权限，想掩盖 B
        家更便宜的事实。先只改数据，再试试连后面的摘要一起重算。
      </p>
      <pre>{`h[i]   = SHA-256(h[i-1] + 记录[i])
sig[i] = 证据链平台私钥签名(h[i])`}</pre>
      <div className="button-row">
        <Button onPress={() => tamper(false)}>只改数据</Button>
        <Button variant="outline" onPress={() => tamper(true)}>
          改数据，并重算后续摘要
        </Button>
        <Button
          variant="outline"
          onPress={() => {
            setRecompute(false);
            setRecords(samples);
          }}
        >
          恢复原样
        </Button>
      </div>
      {failed && (
        <p className="notice" data-tone="bad" role="alert">
          浏览器没有提供加密接口，请通过 HTTPS 或本机地址打开。
        </p>
      )}
      <ol className="records">
        {records.map((text, i) => {
          const row = rows?.[i];
          return (
            <li
              key={i}
              className={
                row && !(row.hashValid && row.signatureValid) ? "broken" : ""
              }
            >
              <b>记录 {i + 1}</b>
              <input
                aria-label={`记录 ${i + 1} 的内容`}
                value={text}
                onChange={(e) => setRecords(records.with(i, e.target.value))}
              />
              {row && (
                <>
                  <span className="tags">
                    <span className={`tag ${row.hashValid ? "good" : "bad"}`}>
                      摘要{row.hashValid ? "一致" : "不符"}
                    </span>
                    <span
                      className={`tag ${row.signatureValid ? "good" : "bad"}`}
                    >
                      签名{row.signatureValid ? "有效" : "无效"}
                    </span>
                  </span>
                  <code>存储的 h = {row.hash.slice(0, 24)}…</code>
                </>
              )}
            </li>
          );
        })}
      </ol>
      <p
        className="notice"
        data-tone={broken ? "bad" : "good"}
        aria-live="polite"
      >
        {rows ? explain(rows) : "正在计算…"}
      </p>
      <div className="halves">
        <div>
          <h2>能查出什么</h2>
          <p>
            已写入的记录被修改或调换顺序，结论用了哪些依据，问题最早出现在哪个事件。
          </p>
        </div>
        <div>
          <h2>查不出什么</h2>
          <p>
            签名不能说明选择最优或计算正确。没有登记、也没有出现在商户账本里的操作也无法核对。外部内容是否真的左右了模型的判断，证据链平台只能证明它被接触或引用过。整库回滚到旧版本，需要外部锚点才能发现。
          </p>
        </div>
      </div>
      <p className="callout">
        这是浏览器里的教学演示，数据是示例，密钥在你打开页面时临时生成。
        {original && `本页签名算法是 ${original.algorithm}。`}
        真正的证据链平台用
        Ed25519，每个智能体也会先签自己的结果，摘要还覆盖事件的上游边，网页不能修改真实记录。
      </p>
    </div>
  );
}
