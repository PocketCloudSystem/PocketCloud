import { useState } from 'preact/hooks';
import { api } from '../api.js';
import { ErrorNote, Loading } from '../components/ui.jsx';
import { act, duration, usePoll } from '../util.js';
import { t } from '../i18n.js';
import { ArrowLeftRight, Ban, Clock, History, MessageSquare, Network, Search } from 'lucide-preact';

const TEXT_TYPES = ['message', 'popup', 'tip', 'title', 'action_bar', 'toast'];

function PlayerActions({ player, servers, onDone }) {
  const [mode, setMode] = useState(null);
  const [text, setText] = useState('');
  const [type, setType] = useState('message');
  const [target, setTarget] = useState('');
  const path = '/v1/players/' + encodeURIComponent(player.name);

  const submit = async (e) => {
    e.preventDefault();
    const call = mode === 'text'
      ? api(path + '/text', { method: 'POST', body: { type, title: text, body: text } })
      : mode === 'kick'
        ? api(path + '/kick', { method: 'POST', body: { reason: text } })
        : api(path + '/transfer', { method: 'POST', body: { server: target || servers[0] } });
    if (await act(call)) { setMode(null); setText(''); onDone(); }
  };

  if (!mode) {
    return (
      <div class="row">
        <button onClick={() => setMode('text')}><MessageSquare size={15} />{t('Message')}</button>
        <button onClick={() => setMode('transfer')}><ArrowLeftRight size={15} />{t('Transfer')}</button>
        <button class="danger" onClick={() => setMode('kick')}><Ban size={15} />{t('Kick')}</button>
      </div>
    );
  }
  return (
    <form class="row wrap" onSubmit={submit}>
      {mode === 'text' && (
        <select value={type} onChange={(e) => setType(e.currentTarget.value)} aria-label={t('Type')}>
          {TEXT_TYPES.map((t) => <option value={t}>{t.replace('_', ' ')}</option>)}
        </select>
      )}
      {mode === 'transfer' ? (
        <select value={target} onChange={(e) => setTarget(e.currentTarget.value)} aria-label={t('Server')} class="grow">
          {servers.map((s) => <option value={s}>{s}</option>)}
        </select>
      ) : (
        <input class="grow" value={text} onInput={(e) => setText(e.currentTarget.value)} autofocus
               placeholder={mode === 'kick' ? t('Reason (optional)') : t('Text')} required={mode === 'text'} aria-label={t('Text')} />
      )}
      <button class={mode === 'kick' ? 'danger' : 'primary'}>{mode === 'kick' ? t('Kick') : mode === 'text' ? t('Send') : t('Transfer')}</button>
      <button type="button" class="ghost" onClick={() => setMode(null)}>{t('Cancel')}</button>
    </form>
  );
}

const when = (ms) => (ms ? new Date(ms).toLocaleString() : '–');

/** Live map: node → server → players; a click on a player opens the details. */
function LiveMap({ players, servers, selected, onSelect }) {
  const byServer = {};
  for (const p of players) (byServer[p.server || p.proxy || '?'] ||= []).push(p);
  const nodes = {};
  for (const s of servers) (nodes[s.node || '?'] ||= []).push(s);
  // players on a server we do not know (yet) still show up
  for (const name of Object.keys(byServer)) if (!servers.some((s) => s.name === name)) (nodes['?'] ||= []).push({ name, template: '' });
  const nodeNames = Object.keys(nodes).sort();
  if (!nodeNames.length) return <p class="muted">{t('No servers are running.')}</p>;
  return (
    <div class="grid map">
      {nodeNames.map((node) => (
        <div class="card map-node" key={node}>
          <h3 class="row"><Network size={16} />{node === '?' ? t('Unknown node') : node}
            <span class="muted small">{t('{n} players', { n: nodes[node].reduce((n, s) => n + (byServer[s.name]?.length || 0), 0) })}</span></h3>
          {nodes[node].sort((a, b) => a.name.localeCompare(b.name)).map((s) => {
            const here = (byServer[s.name] || []).sort((a, b) => a.name.localeCompare(b.name));
            return (
              <div class={'map-server' + (here.length ? '' : ' empty')} key={s.name}>
                <a href={'#/servers/' + encodeURIComponent(s.name)}>{s.name}</a>
                <span class="muted small">{here.length}{s.maxPlayers ? ' / ' + s.maxPlayers : ''}</span>
                <div class="map-players">
                  {here.map((p) => (
                    <button type="button" class={'chip player-chip' + (selected === p.name ? ' active' : '')} key={p.name} onClick={() => onSelect(p.name)}>{p.name}</button>
                  ))}
                </div>
              </div>
            );
          })}
        </div>
      ))}
    </div>
  );
}

/** Stored history of one player: totals and the last sessions. */
function PlayerDetail({ name, live, servers, onDone }) {
  const rec = usePoll(() => api('/v1/player-history/' + encodeURIComponent(name)).catch((e) => (e.status === 404 ? null : Promise.reject(e))), 10000, [name]);
  const r = rec.data;
  const sessions = (r?.sessions || []).slice().reverse();
  const longest = Math.max(1, ...sessions.map((s) => (s.end || Date.now()) - s.start));
  return (
    <div class="card stack">
      <div class="row wrap">
        <h2 class="grow">{name}</h2>
        {live ? <span class="badge ok live">{t('online')}</span> : <span class="badge">{t('offline')}</span>}
      </div>
      {live && <PlayerActions player={live} servers={servers} onDone={onDone} />}
      <ErrorNote error={rec.error} />
      <Loading poll={rec} rows={2} />
      {rec.data === null && <p class="muted">{t('No history yet; players are recorded every 10 seconds.')}</p>}
      {r && (
        <>
          <div class="grid fields">
            <div><span class="muted small">{t('Playtime')}</span><div>{duration(r.playtimeMs)}</div></div>
            <div><span class="muted small">{t('First seen')}</span><div>{when(r.firstSeen)}</div></div>
            <div><span class="muted small">{t('Last seen')}</span><div>{r.online ? t('now') : when(r.lastSeen)}</div></div>
            {r.xuid && <div><span class="muted small">XUID</span><div class="mono small">{r.xuid}</div></div>}
          </div>
          <h3 class="row"><History size={16} />{t('Sessions')}</h3>
          <ul class="sessions">
            {sessions.map((s) => {
              const len = (s.end || Date.now()) - s.start;
              return (
                <li key={s.start + s.server}>
                  <div class="row">
                    <strong class="grow">{s.server || '–'}</strong>
                    <span class="muted small">{when(s.start)} – {s.end ? new Date(s.end).toLocaleTimeString() : t('now')}</span>
                    <span class="small">{duration(len)}</span>
                  </div>
                  <div class="session-bar"><div class={s.end ? '' : 'open'} style={{ width: `${Math.max(2, (len / longest) * 100)}%` }} /></div>
                </li>
              );
            })}
          </ul>
        </>
      )}
    </div>
  );
}

export function Players() {
  const players = usePoll(() => api('/v1/players'), 5000);
  const servers = usePoll(() => api('/v1/servers'), 10000);
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState(null);
  const history = usePoll(() => api('/v1/player-history?limit=100&q=' + encodeURIComponent(query)), 10000, [query]);
  const online = Object.values(players.data || {});
  const serverList = Object.values(servers.data || {});
  const live = selected && online.find((p) => p.name.toLowerCase() === selected.toLowerCase());

  return (
    <section class="stack">
      <h1>{t('Players')} <span class="muted small">{t('{n} online', { n: online.length })}</span></h1>
      <ErrorNote error={players.error || servers.error} />
      <Loading poll={players} />
      {players.data && <LiveMap players={online} servers={serverList} selected={selected} onSelect={setSelected} />}
      <div class="grid split even">
        <div class="card stack">
          <div class="row wrap">
            <h2 class="grow row"><Clock size={18} />{t('History')} <span class="muted small">{t('{n} known', { n: history.data?.total ?? 0 })}</span></h2>
          </div>
          <label class="search-box"><Search size={15} />
            <input type="search" placeholder={t('Search all players, also offline')} value={query} onInput={(e) => setQuery(e.currentTarget.value)} aria-label={t('Search')} />
          </label>
          <ErrorNote error={history.error} />
          <div class="table-wrap">
            <table>
              <thead><tr><th>{t('Name')}</th><th>{t('Last server')}</th><th>{t('Last seen')}</th><th>{t('Playtime')}</th></tr></thead>
              <tbody>
                {(history.data?.players || []).map((p) => (
                  <tr key={p.name} class={'clickable' + (selected === p.name ? ' active' : '')} onClick={() => setSelected(p.name)}>
                    <td>{p.online && <span class="online-dot" title={t('online')} />}{p.name}</td>
                    <td class="muted">{p.server || '–'}</td>
                    <td class="muted small">{p.online ? t('now') : when(p.lastSeen)}</td>
                    <td class="small">{duration(p.playtimeMs)}</td>
                  </tr>
                ))}
                {history.data && !history.data.players.length && <tr><td colSpan="4" class="muted">{query ? t('No player matches the search.') : t('No player was seen yet.')}</td></tr>}
              </tbody>
            </table>
          </div>
        </div>
        {selected
          ? <PlayerDetail name={selected} live={live} servers={serverList.map((s) => s.name).sort()} onDone={players.reload} />
          : <div class="card muted">{t('Pick a player on the map or in the history to see their sessions.')}</div>}
      </div>
    </section>
  );
}
