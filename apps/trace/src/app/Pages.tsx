import { Navigate, Route, Routes, useLocation } from "react-router";
import { Agents } from "../features/agents/Agents";
import { Cases } from "../features/cases/CaseList";
import { CasePage } from "../features/cases/CasePage";
import { Home } from "../features/home/Home";
import { Proof } from "../features/proof/Proof";
import { Rules } from "../features/rules/Rules";
import { Site } from "./Site";
import { Workbench } from "./Workbench";

function Legacy() {
  const { pathname, search, hash } = useLocation();
  return (
    <Navigate
      to={pathname.replace("/workbench", "/trace") + search + hash}
      replace
    />
  );
}
export function Pages() {
  return (
    <Routes>
      <Route element={<Site />}>
        <Route path="/workbench/:id?" element={<Legacy />} />
        <Route path="/trace/:id?" element={<Workbench />} />
        <Route path="/" element={<Home />} />
        <Route path="/cases" element={<Cases />} />
        <Route path="/cases/:key/:id?" element={<CasePage />} />
        <Route path="/rules" element={<Rules />} />
        <Route path="/agents" element={<Agents />} />
        <Route path="/proof" element={<Proof />} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}
