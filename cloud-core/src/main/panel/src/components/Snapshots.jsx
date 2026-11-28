import { api } from '../api.js';
import { act, bytes, usePoll } from '../util.js';
import { t } from '../i18n.js';
import { ConfirmButton } from './ui.jsx';
import { Camera, History, Loader } from 'lucide-preact';

/** Snapshots of a static server: create one, restore one (stops and restarts the server). */
export function Snapshots({ path }) {
  const list = usePoll(() => api(path + '/snapshots'), 3000, [path]);
  const d = list.data;
  if (!d?.static) return null;
  const busy = d.busy;

  const create = () => act(api(path + '/snapshots', { method: 'POST', body: {} })).then(list.reload);
  const restore = (n) => act(api(path + '/snapshots/' + encodeURIComponent(n) + '/restore', { method: 'POST', body: {} })).then(list.reload);

  return (
    <div class="card stack">
      <div class="row wrap">
        <h3 class="grow row"><Camera size={16} />{t('Snapshots')} <span class="muted small">{t('the newest {n} are kept', { n: d.keep })}</span></h3>
        {busy && <span class="badge warn row"><Loader size={13} class="spin" />{busy === 'creating' ? t('creating…') : t('restoring…')}</span>}
        <button class="primary" disabled={!!busy} onClick={create}><Camera size={15} />{t('Create snapshot')}</button>
      </div>
      <p class="muted small">{t('A snapshot saves the whole server folder (worlds, configs, plugins). Restoring stops the server, puts the snapshot in place and starts it again.')}</p>
      <div class="table-wrap">
        <table>
          <thead><tr><th>{t('Snapshot')}</th><th>{t('Size')}</th><th /></tr></thead>
          <tbody>
            {d.snapshots.map((s) => (
              <tr key={s.name}>
                <td>{new Date(s.time).toLocaleString()}</td>
                <td class="muted">{bytes(s.size)}</td>
                <td class="right">
                  <ConfirmButton class="small" disabled={!!busy} confirmText={t('Stop server and restore?')} onConfirm={() => restore(s.name)}>
                    <History size={13} />{t('Restore')}
                  </ConfirmButton>
                </td>
              </tr>
            ))}
            {!d.snapshots.length && <tr><td colSpan="3" class="muted">{t('No snapshots yet.')}</td></tr>}
          </tbody>
        </table>
      </div>
    </div>
  );
}
