import { api, HttpError, onUnauthorized } from "../api/http";
import { createStore } from "./store";

/**
 * Where this browser stands: `choosePassword` while the server is open and nobody has chosen the web
 * password (the first visit), `signedOut` when signing in is needed, `in` otherwise.
 */
export type Session =
  | { phase: "checking" }
  | { phase: "unreachable" }
  | { phase: "choosePassword" }
  | { phase: "signedOut" }
  | { phase: "in"; required: boolean };

export const session = createStore<Session>({ phase: "checking" });

export async function checkSession(): Promise<void> {
  try {
    const s = await api.session();
    if (s.canSetPassword) session.set({ phase: "choosePassword" });
    else if (s.required && !s.signedIn) session.set({ phase: "signedOut" });
    else session.set({ phase: "in", required: s.required });
  } catch {
    // Signed in already: the server is only away for now, the page stays (dimmed by the stream).
    session.set((s) => (s.phase === "in" ? s : { phase: "unreachable" }));
  }
}

/** Why signing in or choosing the password didn't work, for the field's error. */
export type Refusal = { kind: "wrong" } | { kind: "short" } | { kind: "taken" } | { kind: "unreachable" };

function refusal(e: unknown): Refusal {
  if (!(e instanceof HttpError)) return { kind: "unreachable" };
  if (e.status === 400) return { kind: "short" };
  if (e.status === 409) return { kind: "taken" };
  if (e.status === 401) return { kind: "wrong" };
  return { kind: "unreachable" };
}

export async function signIn(password: string): Promise<Refusal | null> {
  try {
    const s = await api.signIn(password);
    session.set({ phase: "in", required: s.required });
    return null;
  } catch (e) {
    return refusal(e);
  }
}

export async function choosePassword(password: string): Promise<Refusal | null> {
  try {
    await api.setPassword(password);
    session.set({ phase: "in", required: true });
    return null;
  } catch (e) {
    const r = refusal(e);
    // Someone else chose it a moment ago: this browser now has to sign in.
    if (r.kind === "taken") await checkSession();
    return r;
  }
}

export async function signOut(): Promise<void> {
  await api.signOut().catch(() => undefined);
  await checkSession();
}

onUnauthorized(() => void checkSession());
