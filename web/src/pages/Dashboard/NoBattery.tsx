import { t } from "../../i18n";
import { SetupList } from "../../ui/SetupList";
import styles from "./NoBattery.module.css";
import { useSetup } from "./useSetup";

/** No battery has reached the server yet: what the server's setup check sees, live; the page turns into the dashboard by itself. */
export function NoBattery() {
  const findings = useSetup();

  return (
    <div className={styles.empty}>
      <svg className={styles.ring} viewBox="0 0 300 300" width="104" height="104" aria-hidden="true">
        <circle cx="150" cy="150" r="120" fill="none" stroke="var(--raise)" strokeWidth="16" />
        <circle cx="150" cy="150" r="120" fill="none" stroke="var(--cyan)" strokeWidth="16" strokeLinecap="round" strokeDasharray="60 754" />
      </svg>
      <h1>{t("nobattery.title")}</h1>
      <SetupList findings={findings} roomy />
    </div>
  );
}
