import { useState } from 'preact/hooks';
import { api } from '../api.js';
import { ErrorNote, Loading, Stat } from '../components/ui.jsx';
import { duration, usePoll } from '../util.js';
import { t } from '../i18n.js';
import { Clock, Crown, TrendingUp, Users as UsersIcon } from 'lucide-preact';

const RANGES = [1, 7, 30];
// the server counts hours in UTC; shift them to the browser's time zone
const OFFSET = Math.round(-new Date().getTimezoneOffset() / 60);
const local = (hourly) => Array.from({ length: 24 }, (_, h) => hourly[((h - OFFSET) % 24 + 24) % 24]);
const when = (ms) => (ms ? new Date(ms).toLocaleString([], { weekday: 'short', hour: '2-digit', minute: '2-digit' }) : '–');

export function Stats() {
  const [days, setDays] = useState(7);
  const stats = usePoll(() => api('/v1/player-stats?days=' + days), 60000, [days]);
  const list = stats.data?.templates || [];
  const total = list.reduce((n, s) => n + s.playtimeMs, 0);
  const top = list[0];
  const busiest = list.reduce((b, s) => (s.peak > (b?.peak || 0) ? s : b), null);
  const hours = list.map((s) => ({ ...s, hours: local(s.hourlyMs) }));
  const maxCell = Math.max(1, ...hours.flatMap((s) => s.hours));

  return (
    <section class="stack">
      <div class="row wrap">
        <h1 class="grow">{t('Statistics')}</h1>
        <div class="segmented" role="group" aria-label={t('Range')}>
          {RANGES.map((d) => <button key={d} class={d === days ? 'active' : ''} onClick={() => setDays(d)}>{d === 1 ? t('24 hours') : t('{n} days', { n: d })}</button>)}
        </div>
      </div>
      <ErrorNote error={stats.error} />
      <Loading poll={stats} />
      {stats.data && !list.length && <p class="card muted">{t('No playtime recorded in this range yet. The player history records every 10 seconds.')}</p>}
      {list.length > 0 && (
        <>
          <div class="grid stats">
            <Stat icon={Crown} label={t('Most played')} value={top.template} sub={t('{p} of the playtime', { p: Math.round((top.playtimeMs / total) * 100) + ' %' })} />
            <Stat icon={Clock} label={t('Playtime')} value={duration(total)} sub={t('all templates')} />
            <Stat icon={UsersIcon} label={t('Players')} value={Math.max(...list.map((s) => s.players))} sub={t('most on one template')} />
            <Stat icon={TrendingUp} label={t('Peak')} value={busiest.peak} sub={`${busiest.template} · ${when(busiest.peakAt)}`} />
          </div>

          <div class="card stack">
            <h2>{t('Playtime per template')}</h2>
            <div class="table-wrap">
              <table class="stats-table">
                <thead><tr><th>{t('Template')}</th><th class="bar-col">{t('Share')}</th><th>{t('Players')}</th><th>{t('Sessions')}</th><th>{t('Avg. session')}</th><th>{t('Peak')}</th></tr></thead>
                <tbody>
                  {list.map((s) => (
                    <tr key={s.template}>
                      <td><a href={'#/templates/' + encodeURIComponent(s.template)}>{s.template}</a></td>
                      <td class="bar-col" title={`${duration(s.playtimeMs)} · ${Math.round((s.playtimeMs / total) * 100)} %`}>
                        <div class="hbar"><div style={{ width: `${(s.playtimeMs / top.playtimeMs) * 100}%` }} /></div>
                        <span class="small">{duration(s.playtimeMs)}</span>
                      </td>
                      <td>{s.players}</td>
                      <td>{s.sessions}</td>
                      <td>{duration(s.playtimeMs / s.sessions)}</td>
                      <td title={when(s.peakAt)}>{s.peak}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>

          <div class="card stack">
            <h2>{t('When is played')}</h2>
            <p class="muted small">{t('Playtime per hour of the day, stronger color = more. Your time zone.')}</p>
            <div class="heatmap-wrap">
              <div class="heatmap" style={{ gridTemplateColumns: `max-content repeat(24, minmax(18px, 1fr))` }}>
                <span />
                {Array.from({ length: 24 }, (_, h) => <span key={h} class="hm-hour">{h % 3 === 0 ? h : ''}</span>)}
                {hours.map((s) => [
                  <span key={s.template} class="hm-label">{s.template}</span>,
                  ...s.hours.map((ms, h) => (
                    <span key={s.template + h} class="hm-cell" title={`${s.template}, ${h}:00–${h + 1}:00: ${duration(ms)}`}
                          style={{ '--v': ms / maxCell }} />
                  )),
                ])}
              </div>
            </div>
          </div>
        </>
      )}
    </section>
  );
}
