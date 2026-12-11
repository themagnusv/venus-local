import { Link } from "react-router";
import type { Device } from "../api/types";
import { t } from "../i18n";
import { activityColor, activityLabel } from "../ui/activity";
import { MiniRing } from "../ui/MiniRing";
import { pagePath, type Page } from "./BatteryPage";
import styles from "./BatteryStrip.module.css";

/** One chip per battery, live, each opening the same page for its battery; with a single battery there is nothing to choose and it stays away. */
export function BatteryStrip({ devices, selected, page }: { devices: Device[]; selected: string; page: Page }) {
  if (devices.length < 2) return null;
  return (
    <nav className={styles.strip} aria-label={t("nav.batteries")}>
      {devices.map((d) => (
        <Link key={d.id} to={pagePath(page, d.id)} className={styles.bat} aria-current={d.id === selected ? "page" : undefined}>
          <MiniRing soc={d.online && d.status ? d.status.soc : null} color={activityColor(d)} />
          <span>
            <b>{d.name}</b>
            <small className={d.online ? undefined : styles.off}>{activityLabel(d)}</small>
          </span>
        </Link>
      ))}
    </nav>
  );
}
