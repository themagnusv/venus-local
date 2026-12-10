import type { ReactNode } from "react";
import type { Quantity } from "../../format";
import { t } from "../../i18n";
import styles from "./Stats.module.css";

/** A figure on its own: label (with the series' colour when it has one), value with its small unit. */
export function Tile({ label, value, color }: { label: string; value: Quantity | string | null; color?: string }) {
  return (
    <div className={styles.tile}>
      <span className={styles.tileLabel}>
        {color && <i style={{ background: color }} />}
        {label}
      </span>
      <span className={styles.tileValue}>
        {value === null ? "—" : typeof value === "string" ? value : <>{value.value}<small>{value.unit}</small></>}
      </span>
    </div>
  );
}

/** Figures as rows: label left, value right. */
export function Rows({ rows }: { rows: [string, ReactNode][] }) {
  return (
    <dl className={styles.rows}>
      {rows.map(([label, value]) => (
        <div key={label}>
          <dt>{label}</dt>
          <dd>{value ?? "—"}</dd>
        </div>
      ))}
    </dl>
  );
}

/** The app's explanation under a chart or a card. */
export const Note = ({ children }: { children: ReactNode }) => <p className={styles.note}>{children}</p>;

/** Nothing recorded in this period. */
export const Empty = ({ text }: { text?: string }) => <p className={styles.empty}>{text ?? t("stats.history_empty")}</p>;

/** Waiting for the first answer: a quiet block the size of a chart. */
export const Placeholder = ({ height = 240 }: { height?: number }) => <div className={styles.placeholder} style={{ height }} aria-busy="true" />;
