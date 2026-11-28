import { useState } from 'preact/hooks';
import { api } from '../api.js';
import { Badge, ErrorNote, Loading } from '../components/ui.jsx';
import { usePoll } from '../util.js';
import { TemplateWizard } from '../components/TemplateWizard.jsx';
import { t } from '../i18n.js';
import { Plus } from 'lucide-preact';

export function Templates() {
  const templates = usePoll(() => api('/v1/templates'), 5000);
  const [creating, setCreating] = useState(false);
  const list = Object.values(templates.data || {}).sort((a, b) => a.name.localeCompare(b.name));

  return (
    <section class="stack">
      <div class="row">
        <h1 class="grow">{t('Templates')}</h1>
        {!creating && <button class="primary" onClick={() => setCreating(true)}><Plus size={15} />{t('New template')}</button>}
      </div>
      {creating && <TemplateWizard onDone={() => setCreating(false)} />}
      <ErrorNote error={templates.error} />
      <Loading poll={templates} />
      <div class="card table-wrap">
        <table>
          <thead><tr><th>{t('Name')}</th><th>{t('Servers')}</th><th>{t('Players')}</th><th>{t('Software')}</th><th /></tr></thead>
          <tbody>
            {list.map((tpl) => (
              <tr key={tpl.name}>
                <td><a href={'#/templates/' + encodeURIComponent(tpl.name)}>{tpl.name}</a></td>
                <td>{tpl.serverCount} / {tpl.maxServers}</td>
                <td>{tpl.playerCount} / {tpl.maxPlayers}</td>
                <td class="muted">{tpl.software}</td>
                <td>
                  {tpl.lobby && <Badge status="ONLINE">{t('lobby')}</Badge>}
                  {tpl.maintenance && <Badge status="PENDING">{t('maintenance')}</Badge>}
                </td>
              </tr>
            ))}
            {templates.data && !list.length && <tr><td colSpan="5" class="muted">{t('No templates yet.')}</td></tr>}
          </tbody>
        </table>
      </div>
    </section>
  );
}
