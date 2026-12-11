import type { ReactNode } from "react";
import styles from "./Card.module.css";

/** A surface on the night with the one lift (DESIGN.md: cards never nest). */
export function Card({ title, action, label, className, children }: { title?: string; action?: ReactNode; label?: string; className?: string; children: ReactNode }) {
  return (
    <section className={className ? `${styles.card} ${className}` : styles.card} aria-label={label ?? title}>
      {(title || action) && (
        <div className={styles.head}>
          {title && <h2 className={styles.title}>{title}</h2>}
          {action}
        </div>
      )}
      {children}
    </section>
  );
}
