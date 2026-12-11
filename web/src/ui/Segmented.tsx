import type { ReactNode } from "react";
import styles from "./Segmented.module.css";

export interface Segment<T> {
  value: T;
  label: ReactNode;
  /** The chosen segment's text colour (an action's colour); the default is primary text. */
  color?: string;
}

/** A few choices in one row, one chosen (the chart's range, a rule's action). */
export function Segmented<T extends string>({ options, value, onChange, label, quiet }: { options: Segment<T>[]; value: T; onChange: (v: T) => void; label?: string; quiet?: boolean }) {
  return (
    <div className={quiet ? `${styles.seg} ${styles.quiet}` : styles.seg} role="group" aria-label={label}>
      {options.map((o) => (
        <button key={o.value} type="button" aria-pressed={value === o.value} onClick={() => onChange(o.value)} style={value === o.value && o.color ? { color: o.color } : undefined}>
          {o.label}
        </button>
      ))}
    </div>
  );
}
