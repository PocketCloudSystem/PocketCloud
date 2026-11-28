import { useEffect, useState } from 'preact/hooks';
import { Gauge, Save } from 'lucide-preact';
import { api } from '../api.js';
import { t } from '../i18n.js';
import { act } from '../util.js';

/** CPU/memory limits: `path` takes PUT {cpuPercent, memoryMb}; 0 = no limit. `method` says how the node enforces them. */
export function LimitsForm({ path, value, supported = true, reason, method, memory = true, title, hint, onSaved }) {
  const [draft, setDraft] = useState(value);
  useEffect(() => setDraft(value), [value.cpuPercent, value.memoryMb]);
  const changed = draft.cpuPercent !== value.cpuPercent || draft.memoryMb !== value.memoryMb;
  const save = async (e) => {
    e.preventDefault();
    if (await act(api(path, { method: 'PUT', body: draft }))) onSaved?.();
  };
  const num = (key) => (e) => setDraft({ ...draft, [key]: Math.max(0, e.currentTarget.valueAsNumber || 0) });

  return (
    <form class="stack-sm" onSubmit={save}>
      {title && <h3><Gauge size={16} class="h-icon" />{title}</h3>}
      {!supported ? <p class="muted small">{t('Limits are not available on this node:')} {reason || t('needs Linux with cgroups, systemd or taskset.')}</p> : (
        <>
          {hint && <p class="muted small">{hint}</p>}
          {method && <p class="muted small">{t('Enforced with: {method}', { method })}{!memory && ' · ' + t('only CPU, rounded up to whole cores; memory comes from the template (maxMemory).')}</p>}
          <div class="grid fields">
            <label class="field">
              <span>{t('CPU (% of one core, 0 = none)')}</span>
              <input type="number" min="0" value={draft.cpuPercent} onInput={num('cpuPercent')} />
            </label>
            <label class="field">
              <span>{t('Memory (MB, 0 = none)')}</span>
              <input type="number" min="0" value={draft.memoryMb} onInput={num('memoryMb')} disabled={!memory && !draft.memoryMb} />
            </label>
          </div>
          <div class="row"><button class="primary" disabled={!changed}><Save size={15} />{t('Apply limits')}</button></div>
        </>
      )}
    </form>
  );
}
