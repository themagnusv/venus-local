import { useState, type FormEvent } from "react";
import { t, useLanguage } from "../../i18n";
import { choosePassword, signIn, type Refusal } from "../../store/session";
import { Logo } from "../../ui/Logo";
import { Spinner } from "../../ui/Spinner";
import styles from "./SignIn.module.css";

const MIN = 8;

function message(r: Exclude<Refusal, { kind: "taken" }>): string {
  switch (r.kind) {
    case "wrong":
      return t("signin.wrong");
    case "short":
      return t("signin.short", MIN);
    case "unreachable":
      return t("stats.hub_failed_title");
  }
}

/** Signing in, or on the first visit choosing the password (twice, at least 8 characters). */
export function SignIn({ choose }: { choose: boolean }) {
  useLanguage();
  const [password, setPassword] = useState("");
  const [repeat, setRepeat] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (choose && password.length < MIN) return setError(t("signin.short", MIN));
    if (choose && password !== repeat) return setError(t("signin.mismatch"));
    setBusy(true);
    const refusal = choose ? await choosePassword(password) : await signIn(password);
    setBusy(false);
    // "taken": another browser chose it first; this form turns into signing in, with nothing wrong yet.
    if (refusal && refusal.kind !== "taken") setError(message(refusal));
  };

  return (
    <main className={styles.page}>
      <form className={styles.card} onSubmit={submit} noValidate>
        <Logo size={44} />
        <h1>{choose ? t("signin.choose") : t("signin.title")}</h1>
        <label className={styles.field}>
          <span>{t("signin.password")}</span>
          <input
            type="password" autoComplete={choose ? "new-password" : "current-password"} autoFocus
            value={password} onChange={(e) => (setPassword(e.target.value), setError(null))}
            aria-invalid={error !== null} aria-describedby={error ? "signin-error" : undefined}
          />
        </label>
        {choose && (
          <label className={styles.field}>
            <span>{t("signin.repeat")}</span>
            <input type="password" autoComplete="new-password" value={repeat} onChange={(e) => (setRepeat(e.target.value), setError(null))} />
          </label>
        )}
        {error && (
          <p id="signin-error" className={styles.error} role="alert">
            {error}
          </p>
        )}
        <button className={styles.button} disabled={busy || password.length === 0}>
          {busy ? <Spinner size={16} /> : choose ? t("signin.save") : t("signin.action")}
        </button>
      </form>
    </main>
  );
}
