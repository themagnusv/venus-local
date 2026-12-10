import type { Ref } from "react";
import styles from "./Switch.module.css";

/** On/off, as the app's switches. */
export function Switch({ on, label, disabled, onChange, ref }: { on: boolean; label: string; disabled?: boolean; onChange: (on: boolean) => void; ref?: Ref<HTMLButtonElement> }) {
  return (
    <button
      ref={ref} type="button" role="switch" className={styles.switch} aria-checked={on} aria-label={label} disabled={disabled}
      onClick={(e) => {
        e.stopPropagation();
        onChange(!on);
      }}
    />
  );
}
