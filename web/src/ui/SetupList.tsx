import type { SetupFinding } from "../api/types";
import { t, type Key } from "../i18n";
import { Icon, type IconName } from "./Icon";
import styles from "./SetupList.module.css";

const STATE: Record<SetupFinding["state"], { icon: IconName; color: string; label: Key }> = {
  ok: { icon: "check", color: "var(--green)", label: "setup.state_ok" },
  warn: { icon: "alert", color: "var(--amber)", label: "setup.state_warn" },
  fail: { icon: "cross", color: "var(--red)", label: "setup.state_fail" },
  off: { icon: "dash", color: "var(--text-3)", label: "setup.state_off" },
};

const TITLE: Record<string, Key> = {
  cloud: "setup.cloud",
  time: "setup.time",
  uploads: "setup.uploads",
  broker: "setup.broker",
  history: "setup.history",
  peer: "setup.peer",
  shared: "setup.shared",
};

/** The server's setup check: a mark and a title per finding (the server's own sentences aren't shown); [roomy] where it is the page. */
export function SetupList({ findings, roomy = false }: { findings: SetupFinding[]; roomy?: boolean }) {
  return (
    <ul className={roomy ? `${styles.checks} ${styles.roomy}` : styles.checks}>
      {findings.map((f) => {
        // A state this page doesn't know yet reads as off rather than breaking the list.
        const state = STATE[f.state] ?? STATE.off;
        return (
          <li key={f.id}>
            <span className={styles.state} style={{ color: state.color }} role="img" aria-label={t(state.label)}>
              <Icon name={state.icon} size={20} />
            </span>
            {TITLE[f.id] ? t(TITLE[f.id]!) : f.title}
          </li>
        );
      })}
    </ul>
  );
}
