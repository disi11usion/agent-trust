import { Link } from "react-router";
import { cases, type CaseKey } from "../../../../shared/src/cases";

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
      <h1 tabIndex={-1}>五个案例，两个领域</h1>
      <p className="muted">
        前四个是买键盘，最后一个是约会议，都会现场运行。证据链平台的代码里没有“键盘”，也没有“会议”，它对两类任务用的是同一套检查。
      </p>
      <CaseCards />
    </div>
  );
}
