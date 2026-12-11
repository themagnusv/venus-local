import { memo } from "react";
import { t } from "../../i18n";
import { Icon } from "../../ui/Icon";
import type { Shown } from "./log";
import styles from "./Log.module.css";

/** One line: time, source, for MQTT the direction, the text (3 lines; the whole line when opened). */
export const LogRow = memo(function LogRow({ line, time, sourceLabel, open, onToggle }: { line: Shown; time: (iso: string) => string; sourceLabel: string; open: boolean; onToggle: (key: string) => void }) {
  return (
    <li>
      <button type="button" className={open ? `${styles.row} ${styles.open}` : styles.row} aria-expanded={open} onClick={() => onToggle(line.key)}>
        <time dateTime={line.ts}>{time(line.ts)}</time>
        <span className={styles.source}>{sourceLabel}</span>
        <span className={styles.direction}>
          {line.direction && (
            <span role="img" aria-label={t(line.direction === "to" ? "log.to_battery" : "log.from_battery")}>
              <Icon name="arrow" size={14} className={line.direction === "from" ? styles.from : undefined} />
            </span>
          )}
        </span>
        <span className={styles.text}>{open ? line.full : line.text}</span>
      </button>
    </li>
  );
});
