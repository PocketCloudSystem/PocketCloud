import {useState} from 'preact/hooks';
import {api} from '../api.js';
import {navigate} from '../router.js';
import {act, bytes, usePoll} from '../util.js';
import {t} from '../i18n.js';
import {
    Check,
    ChevronLeft,
    ChevronRight,
    Gamepad2,
    Home,
    Map as MapIcon,
    Network,
    Puzzle,
    Sparkles
} from 'lucide-preact';

/** Ready-made settings; everything else keeps the cloud's defaults and can be changed on the template page later. */
const PRESETS = [
  { id: 'lobby', icon: Home, type: 'SERVER', label: 'Lobby', text: 'Where players join. Always running, more servers when it fills up.',
    settings: { lobby: true, autoStart: true, deleteOnStop: true, maxPlayerCount: 50, minServerCount: 1, maxServerCount: 3, startNewServerThreshold: 0.8 } },
  { id: 'minigame', icon: Gamepad2, type: 'SERVER', label: 'Minigame', text: 'Short rounds with few players; a new server starts early.',
    settings: { autoStart: true, deleteOnStop: true, maxPlayerCount: 16, minServerCount: 2, maxServerCount: 10, startNewServerThreshold: 0.6, maxMemory: 768 } },
  { id: 'static', icon: MapIcon, type: 'SERVER', label: 'Static (Survival, Build)', text: 'One server that keeps its world and saves on shutdown.',
    settings: { staticServers: true, saveOnShutdown: true, deleteOnStop: false, autoStart: true, maxPlayerCount: 100, minServerCount: 1, maxServerCount: 1, maxMemory: 2048 } },
  { id: 'proxy', icon: Network, type: 'PROXY', label: 'Proxy', text: 'Entry point in front of the lobbies.',
    settings: { autoStart: true, deleteOnStop: true, maxPlayerCount: 500, minServerCount: 1, maxServerCount: 1 } },
  { id: 'empty', icon: Sparkles, type: null, label: 'Empty', text: 'Only the defaults.', settings: {} },
];

const STEPS = ['Preset', 'Software', 'Plugins', 'Create'];

export function TemplateWizard({ onDone }) {
  const softwares = usePoll(() => api('/panel-api/softwares'), 60000);
  const library = usePoll(() => api('/v1/server-plugins'), 30000);
  const [step, setStep] = useState(0);
  const [preset, setPreset] = useState(PRESETS[0]);
  const [name, setName] = useState('');
  const [software, setSoftware] = useState(null);
  const [plugins, setPlugins] = useState([]);
  const [busy, setBusy] = useState(false);

  const allSoftware = softwares.data || [];
  const fitting = allSoftware.filter((s) => !preset.type || s.templateType === preset.type);
  const chosen = fitting.find((s) => s.name === software) || fitting[0];
  const available = library.data?.plugins || [];
  const validName = /^[A-Za-z0-9_-]+$/.test(name);
  const canNext = step === 0 || (step === 1 ? validName && chosen : true);

  const pick = (p) => { setPreset(p); setSoftware(null); setPlugins([]); if (!name) setName(p.id === 'empty' ? '' : p.label.split(' ')[0]); };
  const toggle = (n) => setPlugins(plugins.includes(n) ? plugins.filter((x) => x !== n) : [...plugins, n]);

  const create = async () => {
    setBusy(true);
    try {
      const ok = await act(api('/v1/templates', { method: 'POST', body: { name, templateType: chosen.templateType, serverSoftware: chosen.name, ...preset.settings } }));
      if (!ok) return;
      if (plugins.length) {
        // in a cluster the new template needs a few seconds to reach this node (409/404 until then)
        for (let i = 0; i < 30; i++) {
          try { await api('/v1/templates/' + encodeURIComponent(name) + '/files/plugins', { method: 'POST', body: { plugins } }); break; }
          catch (e) {
            if ((e.status !== 404 && e.status !== 409) || i === 29) { await act(Promise.reject(e)); break; }
            await new Promise((r) => setTimeout(r, 500));
          }
        }
      }
      navigate('/templates/' + encodeURIComponent(name));
    } finally { setBusy(false); }
  };

  return (
    <div class="card stack wizard">
      <ol class="wizard-steps">
        {STEPS.map((s, i) => <li key={s} class={i === step ? 'current' : i < step ? 'done' : ''}>{i < step ? <Check size={13} /> : <span>{i + 1}</span>}{t(s)}</li>)}
      </ol>

      {step === 0 && (
        <div class="grid flags">
          {PRESETS.map((p) => (
            <label class={'check role' + (preset.id === p.id ? ' selected' : '')} key={p.id}>
              <input type="radio" name="preset" checked={preset.id === p.id} onChange={() => pick(p)} />
              <span><strong class="row"><p.icon size={16} />{t(p.label)}</strong><small class="muted">{t(p.text)}</small></span>
            </label>
          ))}
        </div>
      )}

      {step === 1 && (
        <div class="stack">
          <label>{t('Name')}
            <input value={name} onInput={(e) => setName(e.currentTarget.value)} autofocus aria-invalid={name && !validName} />
            {name && !validName && <small class="error">{t('Letters, numbers, _ and -')}</small>}
          </label>
          <div class="grid flags">
            {fitting.map((s) => (
              <label class={'check role' + (chosen?.name === s.name ? ' selected' : '')} key={s.name}>
                <input type="radio" name="software" checked={chosen?.name === s.name} onChange={() => { setSoftware(s.name); setPlugins([]); }} />
                <span><strong>{s.name}</strong><small class="muted">{s.templateType.toLowerCase()}</small></span>
              </label>
            ))}
            {softwares.data && !fitting.length && <p class="muted">{t('No software of this kind is installed.')}</p>}
          </div>
        </div>
      )}

      {step === 2 && (
        <div class="stack">
          {available.length ? (
            <div class="grid flags">
              {available.map((p) => (
                <label class={'check role' + (plugins.includes(p.name) ? ' selected' : '')} key={p.name}>
                  <input type="checkbox" checked={plugins.includes(p.name)} onChange={() => toggle(p.name)} />
                  <span><strong class="row"><Puzzle size={15} />{p.name}</strong><small class="muted">{p.directory ? t('folder') : bytes(p.size)}</small></span>
                </label>
              ))}
            </div>
          ) : (
            <p class="muted">{t('The plugin library is empty. Put plugin files (.phar, .jar) or plugin folders into {folder} on this node; they show up here.',
              { folder: library.data?.folder || 'storage/server-plugins' })}</p>
          )}
        </div>
      )}

      {step === 3 && (
        <dl class="summary">
          <dt>{t('Name')}</dt><dd>{name}</dd>
          <dt>{t('Preset')}</dt><dd>{t(preset.label)}</dd>
          <dt>{t('Software')}</dt><dd>{chosen?.name}</dd>
          <dt>{t('Plugins')}</dt><dd>{plugins.length ? plugins.join(', ') : '–'}</dd>
          {Object.entries(preset.settings).map(([k, v]) => [<dt key={k} class="mono small">{k}</dt>, <dd key={k + 'v'}>{String(v)}</dd>])}
        </dl>
      )}

      <div class="row">
        <button type="button" class="ghost" onClick={step ? () => setStep(step - 1) : onDone}>{step ? <><ChevronLeft size={15} />{t('Back')}</> : t('Cancel')}</button>
        <span class="grow" />
        {step < 3
          ? <button type="button" class="primary" disabled={!canNext} onClick={() => setStep(step + 1)}>{t('Next')}<ChevronRight size={15} /></button>
          : <button type="button" class="primary" disabled={busy} onClick={create}><Check size={15} />{busy && plugins.length ? t('Copying plugins…') : t('Create template')}</button>}
      </div>
    </div>
  );
}
