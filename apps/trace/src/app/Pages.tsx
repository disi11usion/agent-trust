import { Navigate, Route, Routes } from "react-router";
import { Agents } from "../features/agents/Agents";
import { Site } from "./Site";
import { Workbench } from "./Workbench";
export function Pages() {
  return (
    <Routes>
      <Route element={<Site />}>
        <Route path="/agents" element={<Agents />} />
        <Route path="/:id?" element={<Workbench />} />
        <Route path="*" element={<Navigate replace to="/" />} />
      </Route>
    </Routes>
  );
}
