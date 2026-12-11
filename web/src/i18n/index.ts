import { useSyncExternalStore } from "react";
import en from "./en.json";
import uk from "./uk.json";

/**
 * The page's texts, one file per language; missing Ukrainian texts fall back to English.
 * Keys are checked at compile time; placeholders are {1}, {2}, …
 */
export type Key = keyof typeof en;
export type Language = "en" | "uk";

const tables: Record<Language, Record<string, string>> = { en, uk };
const STORAGE = "venus.language";
const listeners = new Set<() => void>();

let language: Language = initial();

function initial(): Language {
  const saved = typeof localStorage === "undefined" ? null : localStorage.getItem(STORAGE);
  if (saved === "en" || saved === "uk") return saved;
  return typeof navigator !== "undefined" && navigator.language.toLowerCase().startsWith("uk") ? "uk" : "en";
}

export function t(key: Key, ...args: (string | number)[]): string {
  const text = tables[language][key] ?? tables.en[key] ?? key;
  return args.length === 0 ? text : text.replace(/\{(\d+)\}/g, (_, n: string) => String(args[Number(n) - 1] ?? ""));
}

/** Whether [key] is one of the page's texts (for names that come from the server, like an integration's id). */
export function isKey(key: string): key is Key {
  return key in tables.en;
}

export function getLanguage(): Language {
  return language;
}

/** The locale numbers and times are written in. */
export function locale(): string {
  return language === "uk" ? "uk-UA" : "en-GB";
}

export function setLanguage(next: Language): void {
  if (next === language) return;
  language = next;
  localStorage.setItem(STORAGE, next);
  document.documentElement.lang = next;
  listeners.forEach((l) => l());
}

export function useLanguage(): Language {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => language,
  );
}
