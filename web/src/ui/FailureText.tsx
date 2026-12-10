import { t, type Key } from "../i18n";
import type { Failure } from "../store/changes";
import { Icon } from "./Icon";
import styles from "./FailureText.module.css";

/** Under the control a change didn't go through at: the app's "didn't accept" when the battery said no, else [failed]. */
export function FailureText({ outcome, failed, className }: { outcome: Failure; failed: Key; className?: string }) {
  return (
    <p className={className ? `${styles.error} ${className}` : styles.error} role="alert">
      <Icon name="alert" size={16} />
      {t(outcome === "refused" ? "common.change_error_not_applied" : failed)}
    </p>
  );
}
