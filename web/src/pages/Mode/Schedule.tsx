import { Fragment, useEffect, useRef, useState } from "react";
import type { Day, Rule, Schedule } from "../../api/types";
import { t } from "../../i18n";
import { Button } from "../../ui/Button";
import { Card } from "../../ui/Card";
import { Icon } from "../../ui/Icon";
import { Spinner } from "../../ui/Spinner";
import { Switch } from "../../ui/Switch";
import { FailureText } from "../../ui/FailureText";
import { RuleEditor } from "./RuleEditor";
import { actionOf, DAYS, dayName, daysText, freeSlot, hm, nowIn, rulesOn, weekDates, whatText } from "./schedule";
import { useRuleChanges } from "./useModeChanges";
import styles from "./Mode.module.css";

/** The minute of the day and the day on the server's clock, moving on with each minute. */
function useNow(zone: string) {
  const [now, setNow] = useState(() => nowIn(zone));
  useEffect(() => {
    setNow(nowIn(zone));
    let every: ReturnType<typeof setInterval> | undefined;
    const tick = () => setNow(nowIn(zone));
    // On the minute, then every minute.
    const first = setTimeout(() => {
      tick();
      every = setInterval(tick, 60_000);
    }, 60_000 - (Date.now() % 60_000));
    return () => (clearTimeout(first), clearInterval(every));
  }, [zone]);
  return now;
}

interface Props {
  deviceId: string;
  schedule: Schedule | null;
  failed: boolean;
  reload: () => void;
  zone: string;
  canChange: boolean;
}

/** Manual mode's rules: a day picker, the day as a 24 h strip, the rules as rows, each editable in place. */
export function ScheduleCard({ deviceId, schedule, failed, reload, zone, canChange }: Props) {
  const now = useNow(zone);
  const [day, setDay] = useState<Day>(now.day);
  const { editing, open, add, change, cancel, save, remove, toggling, toggleFailure, toggle } = useRuleChanges(deviceId, schedule, reload);
  const list = useRef<HTMLDivElement>(null);
  const head = useRef<HTMLDivElement>(null);
  // Where the focus goes when the editor closes: back to its row; after a delete (once the row is
  // gone) or a cancelled new rule, to Add rule; after saving a new rule, to its row once it's there.
  const focusTo = useRef<{ slot: number; after: "row" | "gone" | "new" | "head" } | null>(null);

  useEffect(() => {
    if (editing) {
      const after = editing.busy === "delete" ? "gone" : editing.isNew ? (editing.busy === "save" ? "new" : "head") : "row";
      focusTo.current = { slot: editing.rule.slot, after };
      return;
    }
    const target = focusTo.current;
    if (!target) return;
    const row = list.current?.querySelector<HTMLElement>(`[data-slot="${target.slot}"]`);
    if ((target.after === "gone" && row) || (target.after === "new" && !row)) return; // the reload isn't in yet
    const buttons = head.current?.querySelectorAll<HTMLElement>("button:not(:disabled)");
    const add = buttons?.[buttons.length - 1];
    (target.after === "row" || target.after === "new" ? row : add)?.focus();
    focusTo.current = null;
  }, [editing, schedule]);

  const reloadButton = (
    <button type="button" className={styles.iconButton} aria-label={t("mode.rules_refresh")} title={t("mode.rules_refresh")} onClick={reload}>
      <Icon name="refresh" />
    </button>
  );

  if (!schedule) {
    return (
      <Card className={styles.schedule} label={t("common.mode_manual")}>
        <div className={styles.scheduleHead}>
          <span />
          <div className={styles.scheduleActions}>{failed ? reloadButton : <Spinner size={16} label={t("mode.rules_loading")} />}</div>
        </div>
        <div className={styles.skeleton} aria-busy="true">
          <span style={{ height: 64 }} />
          <span style={{ height: 48 }} />
          <span style={{ height: 48 }} />
        </div>
      </Card>
    );
  }

  const rules = [...schedule.rules].sort((a, b) => a.start.localeCompare(b.start));
  const slot = freeSlot(schedule.rules, schedule.maxRules);
  const locked = !canChange || editing !== null;
  // The strip shows the edit as it's being made.
  const shown = editing ? [...rules.filter((r) => r.slot !== editing.rule.slot), editing.rule] : rules;

  const editor = editing && (
    <RuleEditor
      rule={editing.rule} schedule={schedule} isNew={editing.isNew} busy={editing.busy} failure={editing.failure} canChange={canChange}
      onChange={change} onSave={save} onDelete={remove} onCancel={cancel}
    />
  );

  return (
    <Card className={styles.schedule} label={t("common.mode_manual")}>
      <div ref={head} className={styles.scheduleHead}>
        <DayPicker rules={shown} day={day} today={now.day} zone={zone} onDay={setDay} />
        <div className={styles.scheduleActions}>
          {reloadButton}
          {slot === null ? (
            <span className={styles.full}>{t("mode.rules_full")}</span>
          ) : canChange ? (
            <Button disabled={editing !== null} onClick={add}>
              {t("mode.rules_add")}
            </Button>
          ) : null}
        </div>
      </div>

      <DayStrip rules={shown} day={day} now={day === now.day ? now.minute : null} editing={editing?.rule.slot ?? null} onOpen={(s) => {
        const r = rules.find((x) => x.slot === s);
        if (r && !locked) open(r);
      }} />

      {rules.length === 0 && !editing && <p className={styles.empty}>{t("mode.rules_empty")}</p>}
      {(rules.length > 0 || editing) && (
        <div ref={list} className={styles.rules}>
          {rules.length > 0 && (
            <div className={styles.rulesHead} aria-hidden="true">
              <span>{t("mode.rule_time")}</span>
              <span>{t("mode.rule_days")}</span>
              <span>{t("mode.rule_action")}</span>
            </div>
          )}
          {rules.map((r) => {
            const isOpen = editing?.rule.slot === r.slot && !editing.isNew;
            const action = actionOf(r.action);
            return (
              <Fragment key={r.slot}>
                <div className={`${styles.rule} ${r.enabled ? "" : styles.off} ${isOpen ? styles.open : ""}`}>
                  <button type="button" className={styles.ruleMain} data-slot={r.slot} aria-expanded={isOpen} disabled={locked && !isOpen} onClick={() => (isOpen ? cancel() : !locked && open(r))}>
                    <span className={styles.time}>{r.start}–{r.end}</span>
                    <span className={styles.days}>{daysText(r.days)}</span>
                    <span className={styles.what} style={{ color: r.enabled ? action.color : undefined }}>
                      <Icon name={action.icon} />
                      {whatText(r)}
                    </span>
                  </button>
                  <span className={styles.toggle}>
                    <span className={styles.slot}>{toggling.has(r.slot) && <Spinner size={16} label={t("common.change_rule_saving")} />}</span>
                    <Switch on={r.enabled} label={t("mode.rule_enabled")} disabled={locked || toggling.has(r.slot)} onChange={(on) => void toggle(r, on)} />
                  </span>
                  {toggleFailure?.slot === r.slot && <FailureText outcome={toggleFailure.outcome} failed="common.change_rule_failed" className={styles.rowError} />}
                </div>
                {isOpen && editor}
              </Fragment>
            );
          })}
          {editing?.isNew && (
            <>
              <div className={`${styles.rule} ${styles.open}`}>
                <span className={styles.ruleMain}>
                  <span className={styles.time}>{editing.rule.start}–{editing.rule.end}</span>
                  <span className={styles.days}>{daysText(editing.rule.days)}</span>
                  <span className={styles.what} style={{ color: actionOf(editing.rule.action).color }}>{t("mode.rule_new")}</span>
                </span>
              </div>
              {editor}
            </>
          )}
        </div>
      )}
    </Card>
  );
}

/** The week from Monday: short name, date, and a thin bar with the day's rules; today is where it starts. */
function DayPicker({ rules, day, today, zone, onDay }: { rules: Rule[]; day: Day; today: Day; zone: string; onDay: (d: Day) => void }) {
  const dates = weekDates(zone);
  return (
    <div className={styles.dayPicker} role="group" aria-label={t("mode.rule_days")}>
      {DAYS.map((d, i) => (
        <button key={d} type="button" aria-pressed={d === day} className={d === today ? styles.today : undefined} onClick={() => onDay(d)}>
          {dayName(d)}
          <small>{dates[i]}</small>
          <span className={styles.miniDay} aria-hidden="true">
            {rulesOn(rules, d).map((r) => (
              <i key={r.slot} style={{ left: `${(r.from / 1440) * 100}%`, width: `${((r.to - r.from) / 1440) * 100}%`, background: actionOf(r.action).color, opacity: r.enabled ? 0.9 : 0.25 }} />
            ))}
          </span>
        </button>
      ))}
    </div>
  );
}

/**
 * The chosen day as 24 hours: each rule a block in its action's colour, a now line on today. A picture
 * of the rows below (they say the same to a screen reader); a block opens its rule with the pointer.
 */
function DayStrip({ rules, day, now, editing, onOpen }: { rules: Rule[]; day: Day; now: number | null; editing: number | null; onOpen: (slot: number) => void }) {
  return (
    <div aria-hidden="true">
      <div className={styles.day}>
        {Array.from({ length: 23 }, (_, i) => (
          <span key={i} className={styles.hour} style={{ left: `${((i + 1) / 24) * 100}%` }} />
        ))}
        {rulesOn(rules, day).map((r) => {
          const width = ((r.to - r.from) / 1440) * 100;
          const action = actionOf(r.action);
          return (
            <div
              key={r.slot} className={`${styles.block} ${r.enabled ? "" : styles.blockOff} ${editing === r.slot ? styles.blockEdit : ""}`}
              style={{ left: `${(r.from / 1440) * 100}%`, width: `${width}%`, background: action.color }}
              title={`${r.start}–${r.end} · ${whatText(r)}`} onClick={() => onOpen(r.slot)}
            >
              {width > 3.5 && <Icon name={action.icon} size={14} />}
              {width > 12 ? <span>{whatText(r)}</span> : width > 6 ? <span>{hm(r.from).slice(0, 2)}–{hm(r.to).slice(0, 2)}</span> : null}
            </div>
          );
        })}
        {now !== null && <span className={styles.now} style={{ left: `${(now / 1440) * 100}%` }} />}
      </div>
      <div className={styles.hours}>
        {[0, 4, 8, 12, 16, 20, 24].map((h) => (
          <span key={h}>{hm(h * 60)}</span>
        ))}
      </div>
    </div>
  );
}
