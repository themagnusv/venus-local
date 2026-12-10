import { useEffect, useRef, type CSSProperties } from "react";
import styles from "./Slider.module.css";

interface Props {
  value: number;
  min: number;
  max: number;
  step: number;
  label: string;
  /** The fill's colour (an action's colour). */
  color?: string;
  disabled?: boolean;
  /** Every move. */
  onInput: (v: number) => void;
  /** Let go (the native change event: pointer released anywhere, a key, a screen reader's step). */
  onCommit?: (v: number) => void;
}

/** A range with its filled part, as DESIGN.md's power sliders. */
export function Slider({ value, min, max, step, label, color, disabled, onInput, onCommit }: Props) {
  const input = useRef<HTMLInputElement>(null);
  const commit = useRef(onCommit);
  useEffect(() => {
    commit.current = onCommit;
  });

  // React's onChange is the input event; the native change event comes once per let-go.
  useEffect(() => {
    const el = input.current;
    if (!el) return;
    const done = () => commit.current?.(Number(el.value));
    el.addEventListener("change", done);
    return () => el.removeEventListener("change", done);
  }, []);

  const filled = max > min ? ((value - min) / (max - min)) * 100 : 0;
  return (
    <input
      ref={input} type="range" className={styles.slider} min={min} max={max} step={step} value={value} aria-label={label} disabled={disabled}
      style={{ "--p": `${filled}%`, "--fill": color ?? "var(--cyan)" } as CSSProperties}
      onChange={(e) => onInput(Number(e.target.value))}
    />
  );
}
