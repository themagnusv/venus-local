import { useRef } from "react";
import { Link, useLocation } from "react-router";
import { getLanguage, setLanguage, t, useLanguage, type Language } from "../i18n";
import { session as sessionStore, signOut } from "../store/session";
import { useStore } from "../store/store";
import { setTheme, useTheme } from "../store/theme";
import { Icon, type IconName } from "../ui/Icon";
import { pagePath, type Page } from "./BatteryPage";
import { Logo } from "../ui/Logo";
import styles from "./TopBar.module.css";

/** The battery pages, in the order of the tabs. */
const PAGES: { page: Page; label: () => string; icon: IconName }[] = [
  { page: "", label: () => t("nav.dashboard"), icon: "home" },
  { page: "/mode", label: () => t("mode.mode_title"), icon: "mode" },
  { page: "/stats", label: () => t("stats.stats_title"), icon: "bars" },
  { page: "/settings", label: () => t("settings.settings_title"), icon: "sliders" },
];

/** The battery in the path (`/b/{id}/…`) and which of its pages is open. */
function where(path: string): { id?: string; page: Page } {
  const m = /^(?:\/b\/([^/]+))?(\/mode|\/stats|\/settings)?\/?$/.exec(path);
  return { id: m?.[1], page: (m?.[2] ?? "") as Page };
}

export function TopBar() {
  useLanguage();
  const theme = useTheme();
  const session = useStore(sessionStore);
  const signedInWithPassword = session.phase === "in" && session.required;
  const path = useLocation().pathname;
  const here = where(path);
  const onServer = path.startsWith("/server");
  // Off the battery pages (the server's), the battery links lead back to the one last open.
  const lastBattery = useRef<string | undefined>(undefined);
  if (here.id || !onServer) lastBattery.current = here.id;
  const battery = onServer ? lastBattery.current : here.id;
  return (
    <header className={styles.bar}>
      <Link className={styles.brand} to="/">
        <Logo />
        <span>{t("app.name")}</span>
      </Link>
      <nav className={styles.tabs} aria-label={t("nav.dashboard")}>
        {PAGES.map((p) => {
          const on = !onServer && p.page === here.page;
          return (
            <Link key={p.page} to={pagePath(p.page, battery)} className={on ? `${styles.tab} ${styles.on}` : styles.tab} aria-current={on ? "page" : undefined}>
              <Icon name={p.icon} className={styles.tabIcon} />
              {p.label()}
            </Link>
          );
        })}
        <Link to="/server" className={onServer ? `${styles.tab} ${styles.on}` : styles.tab} aria-current={onServer ? "page" : undefined}>
          <Icon name="server" className={styles.tabIcon} />
          {t("nav.server")}
        </Link>
      </nav>
      <div className={styles.spacer} />
      {/* Light and dark, like the settings' switches: the knob carries the sun or the moon. */}
      <button
        type="button"
        role="switch"
        className={styles.theme}
        aria-checked={theme === "dark"}
        aria-label={t("theme.dark")}
        title={t(theme === "dark" ? "theme.dark" : "theme.light")}
        onClick={() => setTheme(theme === "dark" ? "light" : "dark")}
      >
        <span className={styles.knob}>
          <Icon name={theme === "dark" ? "moon" : "sun"} size={14} />
        </span>
      </button>
      <details className={styles.menu}>
        <summary aria-label={t("common.language")}>
          {getLanguage().toUpperCase()}
          <Icon name="chev" size={16} />
        </summary>
        <div className={styles.panel}>
          {(["en", "uk"] as Language[]).map((l) => (
            <button key={l} aria-pressed={getLanguage() === l} onClick={() => setLanguage(l)}>
              {t(l === "en" ? "language.en" : "language.uk")}
            </button>
          ))}
          {signedInWithPassword && (
            <button className={styles.out} onClick={() => void signOut()}>
              {t("common.signout")}
            </button>
          )}
        </div>
      </details>
    </header>
  );
}
