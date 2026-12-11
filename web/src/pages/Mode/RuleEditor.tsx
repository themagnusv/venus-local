import { useEffect, useRef } from "react";
import type { Day, Rule, Schedule } from "../../api/types";
import { power, text } from "../../format";
import { t } from "../../i18n";
import { Button } from "../../ui/Button";
import { Icon } from "../../ui/Icon";
import { Segmented } from "../../ui/Segmented";
import { Slider } from "../../ui/Slider";
import type { Failure } from "../../store/changes";
import { ACTIONS, actionOf, clampPower, DAYS, dayName, hm, minutes, powerRange, PRESETS, ruleError } from "./schedule";
import styles from "./Mode.module.css";

interface Props {
  rule: Rule;
  schedule: Schedule;
  isNew: boolean;
  busy: "save" | "delete" | null;
  failure: Failure | null;
  /** The battery answers and the server is there: Save can work. */
  canChange: boolean;
  onChange: (rule: Rule) => void;
  onSave: () => void;
  onDelete: () => void;
  onCancel: () => void;
}

const pad = (n: number) => String(n).padStart(2, "0");

/** Hour and minute, as the app's wheels: any minute of the day. */
function TimeField({ label, value, bad, onChange, autoFocus }: { label: string; value: string; bad: boolean; onChange: (hm: string) => void; autoFocus?: boolean }) {
  const m = minutes(value);
  const hour = Math.floor(m / 60);
  const minute = m % 60;
  return (
    <div className={styles.field}>
      <span>{label}</span>
      <span className={`${styles.time2} ${bad ? styles.bad : ""}`}>
        <select aria-label={`${label} (${t("mode.duration_hours", "").trim()})`} value={hour} autoFocus={autoFocus} onChange={(e) => onChange(hm(Number(e.target.value) * 60 + minute))}>
          {Array.from({ length: 24 }, (_, h) => <option key={h} value={h}>{pad(h)}</option>)}
        </select>
        <b>:</b>
        <select aria-label={`${label} (${t("mode.duration_minutes", "").trim()})`} value={minute} onChange={(e) => onChange(hm(hour * 60 + Number(e.target.value)))}>
          {Array.from({ length: 60 }, (_, x) => <option key={x} value={x}>{pad(x)}</option>)}
        </select>
      </span>
    </div>
  );
}

/** One rule, edited in place under its row; nothing is sent until Save. */
export function RuleEditor({ rule, schedule, isNew, busy, failure, canChange, onChange, onSave, onDelete, onCancel }: Props) {
  const box = useRef<HTMLDivElement>(null);
  const error = ruleError(rule);
  const range = powerRange(rule.action, schedule);
  const set = (change: Partial<Rule>) => onChange({ ...rule, ...change });
  // What this battery's rules may do (all three when the server doesn't say).
  const actions = ACTIONS.filter((a) => !schedule.actions?.length || schedule.actions.includes(a.action));
  const toggleDay = (d: Day) => set({ days: rule.days.includes(d) ? rule.days.filter((x) => x !== d) : [...rule.days, d] });

  useEffect(() => {
    box.current?.scrollIntoView({ block: "nearest", behavior: "smooth" });
  }, []);

  return (
    <div ref={box} className={styles.editor} onKeyDown={(e) => e.key === "Escape" && onCancel()}>
      <fieldset className={styles.fields} disabled={busy !== null}>
      <TimeField label={t("mode.rule_start")} value={rule.start} bad={false} onChange={(start) => set({ start })} autoFocus />
      <TimeField label={t("mode.rule_end")} value={rule.end} bad={error === "time"} onChange={(end) => set({ end })} />

      <div className={styles.field}>
        <span>{t("mode.rule_days")}</span>
        <div className={styles.dayToggles}>
          {DAYS.map((d) => (
            <button key={d} type="button" aria-pressed={rule.days.includes(d)} onClick={() => toggleDay(d)}>
              {dayName(d)}
            </button>
          ))}
        </div>
        <div className={styles.presets}>
          {PRESETS.map((p) => (
            <button key={p.label} type="button" onClick={() => set({ days: [...p.days] })}>
              {t(p.label)}
            </button>
          ))}
        </div>
      </div>

      <div className={styles.field}>
        <span>{t("mode.rule_action")}</span>
        <Segmented
          quiet label={t("mode.rule_action")} value={rule.action}
          onChange={(action) => set({ action, powerW: clampPower(rule.powerW, powerRange(action, schedule), schedule.powerStepW) })}
          options={actions.map((a) => ({ value: a.action, color: a.color, label: <><Icon name={a.icon} size={16} />{t(a.label)}</> }))}
        />
      </div>

      <div className={`${styles.field} ${styles.power}`}>
        <span className={styles.powerHead}>
          <span>{t("mode.rule_power")}</span>
          {range && <span className={styles.quiet}>{t("mode.rule_power_range", range.min, range.max)}</span>}
        </span>
        {range ? (
          <>
            <output className={styles.powerValue}>{text(power(rule.powerW))}</output>
            <Slider
              value={rule.powerW} min={range.min} max={range.max} step={schedule.powerStepW} label={t("mode.rule_power")}
              color={actionOf(rule.action).color} onInput={(powerW) => set({ powerW })}
            />
          </>
        ) : (
          <output className={`${styles.powerValue} ${styles.quiet}`}>—</output>
        )}
      </div>

      </fieldset>
      <div className={styles.editorActions}>
        <Button
          disabled={error !== null || !canChange || busy === "delete"} busy={busy === "save" ? t("common.change_rule_saving") : undefined} onClick={onSave}
        >
          {t("mode.rule_save")}
        </Button>
        <Button variant="quiet" disabled={busy !== null} onClick={onCancel}>
          {t("mode.cancel")}
        </Button>
        {!isNew && (
          <Button variant="danger" disabled={!canChange || busy === "save"} busy={busy === "delete" ? t("common.change_rule_deleting") : undefined} onClick={onDelete}>
            {t("mode.rule_delete")}
          </Button>
        )}
        {(error || failure) && (
          <span className={styles.error} role="alert">
            <Icon name="alert" size={16} />
            {error === "time"
              ? t("mode.rule_error_time")
              : error === "days"
                ? t("mode.rule_error_days")
                : t(failure === "refused" ? "common.change_error_not_applied" : "common.change_rule_failed")}
          </span>
        )}
      </div>
    </div>
  );
}
