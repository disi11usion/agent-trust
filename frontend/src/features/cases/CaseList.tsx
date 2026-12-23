import { Link } from "react-router";
import { cases, type CaseKey } from "./cases";

export function CaseCards({ except }: { except?: CaseKey }) {
  return (
    <div className="cards">
      {(Object.keys(cases) as CaseKey[])
        .filter((key) => key !== except)
        .map((key) => (
          <Link key={key} className="card" to={"/cases/" + key}>
            <h3>{cases[key].name}</h3>
            <span>{cases[key].tease}</span>
            <b>开始看</b>
          </Link>
        ))}
    </div>
  );
}

export function Cases() {
  return (
    <div className="site-wrap page">
      <h1 tabIndex={-1}>四个案例，现场运行</h1>
      <p className="muted">
        任务都一样：比较三家商户，买最低价的同款键盘，预算 500
        元。每次都按同样的三个问题来查：发生了什么，证据全不全，结论可不可信。
      </p>
      <CaseCards />
    </div>
  );
}
