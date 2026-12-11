import { useState } from "react";
import { moment } from "../../format";
import { t } from "../../i18n";
import { Icon } from "../../ui/Icon";
import type { Failure } from "./incident";
import styles from "./Stats.module.css";

/** A battery failure: what happened and when; opened, the server's record of it as it is. */
export function FailureRow({ failure, zone }: { failure: Failure; zone: string }) {
  const [open, setOpen] = useState(false);
  return (
    <li>
      <button type="button" className={styles.eventRow} aria-expanded={open} aria-controls={`failure-${failure.id}`} onClick={() => setOpen(!open)}>
        <span className={styles.eventTile} style={{ color: "var(--red)" }}>
          <Icon name="alert" size={16} />
        </span>
        <span className={styles.eventText}>{t(failure.restarted ? "events.restarted" : "events.stopped")}</span>
        <time dateTime={failure.at}>{moment(failure.at, zone)}</time>
        <Icon name="chev" size={16} className={open ? `${styles.eventChev} ${styles.eventChevOpen}` : styles.eventChev} />
      </button>
      {open && (
        // Focusable: it scrolls, and the keys should be able to scroll it.
        <pre id={`failure-${failure.id}`} className={styles.record} tabIndex={0}>
          {failure.summary.trim()}
        </pre>
      )}
    </li>
  );
}
