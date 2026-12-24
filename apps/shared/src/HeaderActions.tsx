import { Button } from "@heroui/react";
import { Moon, Sun } from "lucide-react";
import { useState } from "react";
export function ThemeSwitch() {
  const [dark, setDark] = useState(
    () => document.documentElement.dataset.theme === "dark",
  );
  const label = dark ? "切换至浅色主题" : "切换至石墨主题";
  function toggle() {
    const next = dark ? "light" : "dark";
    document.documentElement.dataset.theme = next;
    setDark(!dark);
    try {
      localStorage.setItem("agenttrust.theme", next);
    } catch {
      // Private browsers can disable storage. The current page still switches.
    }
  }
  return (
    <Button
      variant="ghost"
      className="theme-switch"
      aria-label={label}
      onPress={toggle}
    >
      {dark ? <Sun size={17} /> : <Moon size={17} />}
      <span>{dark ? "浅色主题" : "石墨主题"}</span>
    </Button>
  );
}
