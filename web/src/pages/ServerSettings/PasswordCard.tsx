import { useState } from "react";
import { api, HttpError } from "../../api/http";
import { checkSession } from "../../store/session";
import { t } from "../../i18n";
import { Button } from "../../ui/Button";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import styles from "./ServerSettings.module.css";

const MIN = 8;

type Problem = "wrong" | "short" | "differ" | "failed";

/** Changes the web password (the current one first); while WEB_PASSWORD in .env sets it, only says so. */
export function PasswordCard({ locked }: { locked: boolean }) {
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [repeat, setRepeat] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<{ kind: Problem } | null>(null);
  const [changed, setChanged] = useState(false);

  // Typing again: the last outcome no longer applies.
  const edit = (set: (v: string) => void, value: string) => {
    set(value);
    setChanged(false);
    setProblem(null);
  };

  const save = async () => {
    setChanged(false);
    if (next.length < MIN) return setProblem({ kind: "short" });
    if (next !== repeat) return setProblem({ kind: "differ" });
    setBusy(true);
    setProblem(null);
    try {
      await api.changePassword(current, next);
      setCurrent("");
      setNext("");
      setRepeat("");
      setChanged(true);
    } catch (e) {
      if (!(e instanceof HttpError)) setProblem({ kind: "failed" });
      else if (e.status === 401) {
        // Signed out meanwhile (the session ran out, or another tab changed the password): sign-in takes over.
        await checkSession();
        setProblem({ kind: "wrong" });
      }
      else if (e.status === 400) setProblem({ kind: "short" });
      else setProblem({ kind: "failed" });
    } finally {
      setBusy(false);
    }
  };

  const message =
    problem?.kind === "wrong" ? t("signin.wrong")
    : problem?.kind === "short" ? t("signin.short", MIN)
    : problem?.kind === "differ" ? t("signin.mismatch")
    : problem?.kind === "failed" ? t("common.change_failed")
    : null;

  return (
    <Card title={t("server_settings.password")}>
      {locked ? (
        <p className={styles.env}>{t("server_settings.env")}</p>
      ) : (
        <form className={styles.form} onSubmit={(e) => (e.preventDefault(), !busy && void save())}>
          <label className={styles.label}>
            {t("server_settings.current")}
            <input className={styles.field} type="password" autoComplete="current-password" value={current} aria-invalid={problem?.kind === "wrong" || undefined} aria-describedby={problem?.kind === "wrong" ? "password-problem" : undefined} onChange={(e) => edit(setCurrent, e.target.value)} />
          </label>
          <label className={styles.label}>
            {t("server_settings.new")}
            <input className={styles.field} type="password" autoComplete="new-password" value={next} aria-invalid={problem?.kind === "short" || undefined} aria-describedby={problem?.kind === "short" ? "password-problem" : undefined} onChange={(e) => edit(setNext, e.target.value)} />
          </label>
          <label className={styles.label}>
            {t("signin.repeat")}
            <input className={styles.field} type="password" autoComplete="new-password" value={repeat} aria-invalid={problem?.kind === "differ" || undefined} aria-describedby={problem?.kind === "differ" ? "password-problem" : undefined} onChange={(e) => edit(setRepeat, e.target.value)} />
          </label>
          <div className={styles.actions}>
            <Button type="submit" disabled={!current || !next || !repeat} busy={busy ? t("settings.save") : undefined}>
              {t("settings.save")}
            </Button>
            {/* Always there, so the outcome is read out when it appears. */}
            <span className={styles.done} role="status">
              {changed && (
                <>
                  <Icon name="check" size={16} />
                  {t("server_settings.changed")}
                </>
              )}
            </span>
          </div>
          {message && (
            <p id="password-problem" className={styles.error} role="alert">
              <Icon name="alert" size={16} />
              {message}
            </p>
          )}
        </form>
      )}
    </Card>
  );
}
