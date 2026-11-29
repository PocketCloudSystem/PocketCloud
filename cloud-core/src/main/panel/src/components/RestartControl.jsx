import { useState } from 'preact/hooks';
import { api } from '../api.js';
import { act, usePoll } from '../util.js';
import { t } from '../i18n.js';
import { Megaphone, RotateCw, X } from 'lucide-preact';

const CHOICES = [0, 60, 300, 600, 900, 1800];
const label = (s) => (s === 0 ? t('now') : t('in {n} min', { n: s / 60 }));
const clock = (s) => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;

/** Rolling restart of a template, optionally after a countdown that is announced to its players. */
export function RestartControl({ path, open, onClose }) {
  const state = usePoll(() => api(path + '/restart'), 2000, [path]);
  const [countdown, setCountdown] = useState(300);
  const [message, setMessage] = useState(t('§eThis server restarts in §c{time}§e.'));
  const s = state.data;

  const start = async (e) => {
    e.preventDefault();
    if (await act(api(path + '/restart', { method: 'POST', body: { countdown, message } }))) { onClose(); state.reload(); }
  };
  const cancel = () => act(api(path + '/restart', { method: 'DELETE' })).then(state.reload);

  if (s?.running) {
    return (
      <div class="card row wrap restart-banner">
        <RotateCw size={18} class={s.secondsLeft ? '' : 'spin'} />
        <strong class="grow">{s.secondsLeft ? t('Rolling restart in {time}', { time: clock(s.secondsLeft) }) : t('Servers are being restarted one after another…')}</strong>
        {s.secondsLeft > 0 && <button class="danger" onClick={cancel}><X size={15} />{t('Cancel restart')}</button>}
      </div>
    );
  }
  if (!open) return null;
  return (
    <form class="card stack restart-form" onSubmit={start}>
      <div class="row wrap">
        <strong class="grow">{t('Rolling restart')}</strong>
        <div class="segmented" role="group" aria-label={t('When')}>
          {CHOICES.map((c) => <button type="button" key={c} class={c === countdown ? 'active' : ''} onClick={() => setCountdown(c)}>{label(c)}</button>)}
        </div>
      </div>
      {countdown > 0 && (
        <label class="field"><span class="row"><Megaphone size={14} />{t('Message to the players on these servers ({time} = time left)')}</span>
          <input value={message} onInput={(e) => setMessage(e.currentTarget.value)} required />
        </label>
      )}
      <p class="muted small">{t('A new server starts before each old one stops; the players of a stopped server go to a lobby.')}</p>
      <div class="row">
        <button class="primary"><RotateCw size={15} />{countdown ? t('Start countdown') : t('Restart now')}</button>
        <button type="button" class="ghost" onClick={onClose}>{t('Cancel')}</button>
      </div>
    </form>
  );
}
