import { Navigate, Route, Routes, useLocation } from "react-router";
import { Agents } from "../features/agents/Agents";
import { Cases } from "../features/cases/CaseList";
import { CasePage } from "../features/cases/CasePage";
import { Home } from "../features/home/Home";
import { Proof } from "../features/proof/Proof";
import { Rules } from "../features/rules/Rules";
import { Site } from "./Site";
import { Workbench } from "./Workbench";

const examples = ["#standard", "#wrong", "#omission"];

// Published example links use the root address with a hash. Keep them working.
function Entry() {
  const { hash } = useLocation();
  return examples.includes(hash) ? (
    <Navigate to={{ pathname: "/workbench", hash }} replace />
  ) : (
    <Home />
  );
}

export function Pages() {
  return (
    <Routes>
      <Route element={<Site />}>
        <Route path="/workbench/:id?" element={<Workbench />} />
        <Route path="/" element={<Entry />} />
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
