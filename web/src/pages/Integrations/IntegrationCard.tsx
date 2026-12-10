import { useState } from "react";
import { api } from "../../api/http";
import type { Integration, IntegrationField } from "../../api/types";
import { isKey, t, type Key } from "../../i18n";
import { Button } from "../../ui/Button";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import { Spinner } from "../../ui/Spinner";
import { Switch } from "../../ui/Switch";
import styles from "./Integrations.module.css";

/** The page's word for an integration or a setting when it has one; a plugin's own name otherwise. */
const label = (name: string) => {
  const key = `integrations.${name}`;
  return isKey(key) ? t(key) : name;
};

/** The server's own words for the states every integration has, in the page's language; the rest (connection details) as they come. */
const STATES: Record<string, Key> = { "Not configured": "integrations.not_configured", "Switched off": "integrations.switched_off", Started: "integrations.started" };

/** Settings that are a yes/no ("1" or nothing). */
const TOGGLES = new Set(["HA_ALLOW_RISKY"]);

type Busy = "save" | "test" | "switch" | "remove" | null;

/**
 * One integration: on/off, how it is doing (the server's own line), its settings, Save and Test.
 * A secret is never shown: dots say it is set, and a field left empty keeps it.
 */
export function IntegrationCard({ integration, onChanged }: { integration: Integration; onChanged: (next: Integration) => void }) {
  const fields = integration.fields ?? [];
  const [draft, setDraft] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState<Busy>(null);
  const [outcome, setOutcome] = useState<{ ok: boolean; text: string } | null>(null);
  /** Where the last thing pressed failed: said next to it. */
  const [failed, setFailed] = useState<Exclude<Busy, null> | null>(null);
  const on = integration.enabled !== false;
  const changed = Object.keys(draft).length > 0;

  const run = async (kind: Exclude<Busy, null>, work: () => Promise<void>) => {
    setBusy(kind);
    setFailed(null);
    setOutcome(null);
    try {
      await work();
    } catch {
      setFailed(kind);
    } finally {
      setBusy(null);
    }
  };

  const save = () =>
    run("save", async () => {
      onChanged(await api.saveIntegration(integration.id, { values: draft }));
      setDraft({});
    });
  const test = () =>
    run("test", async () => {
      // Unsaved settings first: the test is of what will run.
      if (changed) {
        onChanged(await api.saveIntegration(integration.id, { values: draft }));
        setDraft({});
      }
      setOutcome(await api.testIntegration(integration.id));
    });
  const remove = (name: string) => run("remove", async () => onChanged(await api.saveIntegration(integration.id, { clear: [name] })));
  const toggle = (next: boolean) => run("switch", async () => onChanged(await api.saveIntegration(integration.id, { enabled: next })));

  const edit = (f: IntegrationField, value: string) => {
    setOutcome(null);
    // Back to what is stored: no longer a change.
    const stored = f.secret ? "" : (f.value ?? "");
    setDraft((now) => {
      const rest = Object.fromEntries(Object.entries(now).filter(([name]) => name !== f.name));
      return value === stored ? rest : { ...rest, [f.name]: value };
    });
  };

  const state = !on || !integration.configured ? "var(--text-3)" : integration.ok === false ? "var(--red)" : "var(--green)";

  return (
    <Card
      title={label(integration.id)}
      action={
        <span className={styles.switch}>
          {busy === "switch" && <Spinner size={16} label={label(integration.id)} />}
          <Switch on={on} label={label(integration.id)} disabled={busy !== null} onChange={(v) => void toggle(v)} />
        </span>
      }
    >
      <p className={styles.state}>
        <span className={styles.dot} style={{ background: state }} aria-hidden="true" />
        {STATES[integration.text] ? t(STATES[integration.text]!) : <span lang="en">{integration.text}</span>}
      </p>
      {failed === "switch" && (
        <p className={styles.error} role="alert">
          <Icon name="alert" size={16} />
          {t("common.change_failed")}
        </p>
      )}
      {fields.length > 0 && (
        <form className={styles.fields} onSubmit={(e) => (e.preventDefault(), busy === null && changed && void save())}>
          {fields.map((f) => {
            const value = draft[f.name] ?? (f.secret ? "" : (f.value ?? ""));
            if (TOGGLES.has(f.name))
              return (
                <div key={f.name} className={styles.toggleRow}>
                  <span>{label(f.name)}</span>
                  {f.locked ? (
                    <span className={styles.env}>
                      <span className={styles.envValue}>{t(f.value === "1" ? "common.on" : "mode.rules_off")}</span> · {t("server_settings.env")}
                    </span>
                  ) : (
                    <Switch on={value === "1"} label={label(f.name)} disabled={busy !== null} onChange={(v) => edit(f, v ? "1" : "")} />
                  )}
                </div>
              );
            return (
              <label key={f.name} className={styles.label}>
                {label(f.name)}
                {f.locked ? (
                  <span className={styles.env}>
                    <span className={styles.envValue}>{f.secret ? "••••••••" : f.value}</span> · {t("server_settings.env")}
                  </span>
                ) : (
                  <span className={styles.inputRow}>
                    <input
                    className={styles.field}
                    type={f.secret ? "password" : "text"}
                    autoComplete="off"
                    spellCheck={false}
                    value={value}
                    placeholder={f.secret && f.set ? "••••••••" : f.default}
                    onChange={(e) => edit(f, e.target.value)}
                  />
                  {f.secret && f.set && !f.required && draft[f.name] === undefined && (
                    <Button variant="quiet" disabled={busy !== null} busy={busy === "remove" ? t("integrations.remove") : undefined} onClick={() => void remove(f.name)}>
                      {t("integrations.remove")}
                    </Button>
                  )}
                  </span>
                )}
              </label>
            );
          })}
          <div className={styles.actions}>
            <Button type="submit" disabled={!changed || busy !== null} busy={busy === "save" ? t("integrations.save") : undefined}>
              {t("integrations.save")}
            </Button>
            <Button variant="quiet" disabled={(!integration.configured && !changed) || !on || busy !== null} busy={busy === "test" ? t("integrations.test") : undefined} onClick={() => void test()}>
              {t("integrations.test")}
            </Button>
          </div>
        </form>
      )}
      <div role="status">
        {outcome && (
          <p className={outcome.ok ? styles.ok : styles.error}>
            <Icon name={outcome.ok ? "check" : "alert"} size={16} />
            <span lang="en">{outcome.text}</span>
          </p>
        )}
      </div>
      {(failed === "save" || failed === "test" || failed === "remove") && (
        <p className={styles.error} role="alert">
          <Icon name="alert" size={16} />
          {t(failed === "test" ? "integrations.test_failed" : "common.change_failed")}
        </p>
      )}
    </Card>
  );
}
