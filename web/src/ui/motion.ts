import { useEffect, useState } from "react";

/** No motion: the user asked for it, or a still screenshot is being taken (`?still`). */
export const reducedMotion = () =>
  (typeof matchMedia !== "undefined" && matchMedia("(prefers-reduced-motion: reduce)").matches) || document.documentElement.classList.contains("still");

/** The arrival (ring sweep, count-up) plays once per page load, not on every battery switch or live update. */
let arrived = false;
export const hasArrived = () => arrived;
export const markArrived = () => {
  arrived = true;
};

/** A number that counts up on the first load and then simply follows its value. */
export function useCountUp(value: number | null): number | null {
  const [shown, setShown] = useState(arrived || reducedMotion() || value === null ? value : 0);
  useEffect(() => {
    if (value === null || arrived || reducedMotion()) return setShown(value);
    const start = performance.now();
    let frame = 0;
    const step = (now: number) => {
      const p = Math.min(1, (now - start) / 1000);
      setShown(value * (1 - Math.pow(1 - p, 4)));
      if (p < 1) frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    return () => cancelAnimationFrame(frame);
  }, [value]);
  return shown;
}
