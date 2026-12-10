import { useSyncExternalStore } from "react";

export type Theme = "light" | "dark";

/** The cookie holding a theme the person chose; without one the page follows the device. */
const COOKIE = "venus.theme";
const media = typeof matchMedia === "undefined" ? null : matchMedia("(prefers-color-scheme: light)");
const listeners = new Set<() => void>();

let chosen: Theme | null = saved();

function saved(): Theme | null {
  if (typeof document === "undefined") return null;
  const value = /(?:^|;\s*)venus\.theme=(light|dark)/.exec(document.cookie)?.[1];
  return (value as Theme | undefined) ?? null;
}

function current(): Theme {
  return chosen ?? (media?.matches ? "light" : "dark");
}

/** Sets the page's colours (index.html did it once before the first paint) and the browser bar's. */
function apply(): void {
  const light = current() === "light";
  document.documentElement.dataset.theme = light ? "light" : "dark";
  document.querySelector('meta[name="theme-color"]')?.setAttribute("content", light ? "#f3f5f7" : "#07090c");
  listeners.forEach((l) => l());
}

// Until a theme is chosen the page follows the device when it switches (at sunset, say).
media?.addEventListener("change", () => chosen === null && apply());
if (typeof document !== "undefined") apply();

/** Chosen from here on, in this browser (a year, renewed with each choice). */
export function setTheme(next: Theme): void {
  chosen = next;
  document.cookie = `${COOKIE}=${next}; path=/; max-age=${365 * 24 * 3600}; SameSite=Lax`;
  apply();
}

/** The theme shown: the chosen one, else the device's. */
export function useTheme(): Theme {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    current,
  );
}
