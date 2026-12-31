import { HashRouter, Route, Routes } from "react-router";
import Index from "@/pages/Index";
import NotFound from "@/pages/NotFound";

// Hash routes keep deep links inside the project's preview URL on static hosts.
export default function App() {
  return (
    <HashRouter>
      <Routes>
        <Route path="/" element={<Index />} />
        <Route path="*" element={<NotFound />} />
      </Routes>
    </HashRouter>
  );
}
