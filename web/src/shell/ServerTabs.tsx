import { Link, useLocation } from "react-router";
import { t, type Key } from "../i18n";
import seg from "../ui/Segmented.module.css";
import styles from "./ServerTabs.module.css";

const TABS: { path: string; label: Key }[] = [
  { path: "/server", label: "nav.server_status" },
  { path: "/server/log", label: "log.title" },
  { path: "/server/integrations", label: "nav.server_integrations" },
  { path: "/server/settings", label: "nav.server_settings" },
];

/** The Server pages, one row of tabs (the same look as Statistics' tabs). */
export function ServerTabs() {
  const here = useLocation().pathname.replace(/\/$/, "");
  return (
    <nav className={`${seg.seg} ${styles.tabs}`} aria-label={t("nav.server")}>
      {TABS.map((tab) => (
        <Link key={tab.path} to={tab.path} aria-current={here === tab.path ? "page" : undefined}>
          {t(tab.label)}
        </Link>
      ))}
    </nav>
  );
}
