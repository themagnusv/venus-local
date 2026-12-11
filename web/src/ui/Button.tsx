import type { ButtonHTMLAttributes, Ref } from "react";
import { Spinner } from "./Spinner";
import styles from "./Button.module.css";

type Props = ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: "primary" | "quiet" | "ghost" | "danger";
  /** Sending: a spinner over the label, which keeps its room so nothing beside it moves; [busy] names it. */
  busy?: string;
  ref?: Ref<HTMLButtonElement>;
};

/** DESIGN.md's buttons: primary (cyan), quiet (text), ghost (cyan text), danger (red text). */
export function Button({ variant = "primary", busy, className, children, disabled, ...rest }: Props) {
  return (
    <button type="button" className={`${styles.button} ${styles[variant]} ${className ?? ""}`} data-variant={variant} disabled={disabled || busy !== undefined} aria-busy={busy !== undefined || undefined} {...rest}>
      <span className={busy !== undefined ? styles.hidden : styles.label}>{children}</span>
      {busy !== undefined && (
        <span className={styles.spinner}>
          <Spinner size={16} label={busy} />
        </span>
      )}
    </button>
  );
}
