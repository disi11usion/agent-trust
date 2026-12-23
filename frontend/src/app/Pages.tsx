import { Navigate, Route, Routes, useLocation } from "react-router";
import { Workbench } from "./Workbench";

// Published example links use the root address with a hash. Keep them working.
function Entry() {
  const { hash } = useLocation();
  return <Navigate to={{ pathname: "/workbench", hash }} replace />;
}

export function Pages() {
  return (
    <Routes>
      <Route path="/workbench/:id?" element={<Workbench />} />
      <Route path="*" element={<Entry />} />
    </Routes>
  );
}
