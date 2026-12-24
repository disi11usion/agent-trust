import { Button } from "@heroui/react";
import { useEffect, useState } from "react";
import type { Agent } from "../../../../shared/src/model";
import { Tag } from "../../../../shared/src/Raw";
import { altered, contract, digest } from "./describe";

/** Show why an approved description cannot be edited quietly. Nothing is sent anywhere. */
export function Approval({ agent }: { agent: Agent }) {
  const [edited, edit] = useState(false);
  const [hashes, set] = useState<[string, string]>();
  const approved = contract(agent);
  const reported = edited ? contract(altered(agent)) : approved;
  useEffect(() => {
    let current = true;
    Promise.all([digest(approved), digest(reported)]).then(
      (next) => current && set(next),
      () => undefined,
    );
    return () => {
      current = false;
    };
  }, [approved, reported]);
  const same = hashes?.[0] === hashes?.[1];
  return (
    <section className="panel">
      <h2>偷偷改一处会怎样</h2>
      <p>管理员批准的是文件的摘要。内容变一个字节，摘要就变，需要重新批准。</p>
      <Button onPress={() => edit(!edited)}>
        {edited ? "改回来" : "改一处再上报"}
      </Button>
      {hashes ? (
        <ul className="checks">
          <li>
            <span>
              已批准的摘要
              <small>
                <code>{hashes[0].slice(0, 32)}…</code>
              </small>
            </span>
          </li>
          <li>
            <span>
              这次上报的摘要
              <small>
                <code>{hashes[1].slice(0, 32)}…</code>
              </small>
            </span>
            <Tag
              tone={same ? "good" : "bad"}
              label={same ? "已批准" : "拒绝"}
            />
          </li>
        </ul>
      ) : (
        <p>正在计算…</p>
      )}
      {!same && (
        <p>
          真实的证据链平台会返回 403 <code>CONTRACT_NOT_APPROVED</code>
          ，并留下这次拒绝的记录。
        </p>
      )}
      <p className="muted">
        这两个摘要由浏览器按下面的内容现算，只用来演示。证据链平台登记的摘要是{" "}
        <code>{agent.digest.slice(0, 16)}…</code>，算的是契约文件的原始字节。
      </p>
      <details>
        <summary>看契约内容</summary>
        <pre tabIndex={0}>{reported}</pre>
      </details>
    </section>
  );
}
