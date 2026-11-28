import { useEffect, useState } from 'preact/hooks';
import { Gauge, Save } from 'lucide-preact';
import { api } from '../api.js';
import { t } from '../i18n.js';
import { act } from '../util.js';

/** Hard CPU/memory limits (cgroups): `path` takes PUT {cpuPercent, memoryMb}; 0 = no limit. */
export function LimitsForm({ path, value, supported = true, reason, title, hint, onSaved }) {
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
      {!supported ? <p class="muted small">{t('Limits are not available on this node:')} {reason || t('needs root and cgroups (Linux).')}</p> : (
        <>
          {hint && <p class="muted small">{hint}</p>}
          <div class="grid fields">
            <label class="field">
              <span>{t('CPU (% of one core, 0 = none)')}</span>
              <input type="number" min="0" value={draft.cpuPercent} onInput={num('cpuPercent')} />
            </label>
            <label class="field">
              <span>{t('Memory (MB, 0 = none)')}</span>
              <input type="number" min="0" value={draft.memoryMb} onInput={num('memoryMb')} />
            </label>
          </div>
          <div class="row"><button class="primary" disabled={!changed}><Save size={15} />{t('Apply limits')}</button></div>
        </>
      )}
    </form>
  );
}
