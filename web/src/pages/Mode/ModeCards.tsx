import type { Device, Setting, WorkMode } from "../../api/types";
import { power, text } from "../../format";
import { t } from "../../i18n";
import { Button } from "../../ui/Button";
import { Icon } from "../../ui/Icon";
import { MODE } from "../../ui/modes";
import { Slider } from "../../ui/Slider";
import { Spinner } from "../../ui/Spinner";
import { FailureText } from "../../ui/FailureText";
import { useUpsPower, type useModeSwitch } from "./useModeChanges";
import styles from "./Mode.module.css";

/**
 * The modes that work through this server, UPS first as in the design: Self-consumption only while it
 * is the battery's mode (it needs a meter the server can't see), AI optimisation never (it needs the
 * vendor cloud).
 */
function modesOf(device: Device, current: WorkMode | undefined): WorkMode[] {
  const order: WorkMode[] = ["Ups", "Manual", "SelfConsumption"];
  return order.filter((m) => device.modes.includes(m) && (m !== "SelfConsumption" || current === m));
}

interface Props {
  device: Device;
  settings: Setting[] | null;
  canChange: boolean;
  modeSwitch: ReturnType<typeof useModeSwitch>;
}

/** The mode cards: the current one outlined, the others with Apply; UPS carries its charging power. */
export function ModeCards({ device, settings, canChange, modeSwitch }: Props) {
  const { current, switching, failure, apply } = modeSwitch;
  const ups = settings?.find((s) => s.id === "UpsChargePower");
  return (
    <div className={styles.modes}>
      {modesOf(device, current).map((mode) => {
        const info = MODE[mode];
        const isCurrent = mode === current && !switching;
        // As the app: while switching, the target carries the selection and the old mode waits.
        const chosen = isCurrent || switching === mode;
        return (
          <section key={mode} className={styles.mode} aria-current={chosen || undefined} aria-busy={switching === mode || undefined} aria-label={t(info.name)}>
            <span className={styles.modeIcon}>
              <Icon name={info.icon} size={22} />
            </span>
            <div className={styles.modeBody}>
              <div className={styles.modeTop}>
                <h2>{t(info.name)}</h2>
                {isCurrent ? (
                  <Icon name="check" className={styles.check} />
                ) : switching === mode ? (
                  <Spinner size={16} label={t("common.change_mode_running", t(info.name))} />
                ) : switching || !canChange ? null : (
                  <Button variant="ghost" onClick={() => void apply(mode)}>
                    {t("mode.mode_apply")}
                  </Button>
                )}
              </div>
              {info.description && <p>{t(info.description)}</p>}
              {failure?.mode === mode && <FailureText outcome={failure.outcome} failed="common.change_mode_failed" />}
            </div>
            {mode === "Ups" && isCurrent && ups && <UpsPower deviceId={device.id} setting={ups} canChange={canChange} />}
          </section>
        );
      })}
    </div>
  );
}

/** UPS charging power: the slider sends on letting go; a spinner beside it while the battery hasn't confirmed. */
function UpsPower({ deviceId, setting, canChange }: { deviceId: string; setting: Setting; canChange: boolean }) {
  const { value, pending, failure, move, commit } = useUpsPower(deviceId, setting);
  return (
    <div className={styles.extra}>
      <div className={styles.ups}>
        <span className={styles.upsLabel}>{t("mode.ups_power")}</span>
        {value === null ? (
          <output className={styles.upsValue}>—</output>
        ) : (
          <>
            <Slider
              value={value} min={setting.min ?? 100} max={setting.max ?? 2500} step={setting.step ?? 50} label={t("mode.ups_power")} color="var(--green)"
              disabled={!canChange} onInput={move} onCommit={commit}
            />
            <span className={styles.slot}>{pending && <Spinner size={16} label={t("mode.ups_power")} />}</span>
            <output className={styles.upsValue}>{text(power(value))}</output>
          </>
        )}
      </div>
      {failure && <FailureText outcome={failure} failed="common.change_setting_failed" />}
    </div>
  );
}
