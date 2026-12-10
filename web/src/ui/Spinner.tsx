import styles from "./Spinner.module.css";

/** Busy at the control that's busy (DESIGN.md: a spinner, never a sentence). */
export function Spinner({ size = 14, label }: { size?: number; label?: string }) {
  return <span className={styles.spin} style={{ width: size, height: size }} role={label ? "status" : undefined} aria-label={label} />;
}
