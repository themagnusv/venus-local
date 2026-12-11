import { t } from "../i18n";
import { Icon } from "../ui/Icon";
import styles from "./ConnectionBanner.module.css";

/** The server can't be reached: the values below may be old (the app's words). */
export function ConnectionBanner() {
  return (
    <div className={styles.banner} role="status">
      <Icon name="off" />
      <span>{t("stats.hub_failed_title")}</span>
    </div>
  );
}
