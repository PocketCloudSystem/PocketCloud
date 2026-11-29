import {h} from 'preact';
import {
    Archive,
    BarChart3,
    Boxes,
    Bug,
    Clock,
    Layers,
    LayoutDashboard,
    Network,
    Puzzle,
    Server as ServerIcon,
    Terminal,
    UserCog,
    Users as UsersIcon,
    Wrench
} from 'lucide-preact';
import {Overview} from './Overview.jsx';
import {Servers} from './Servers.jsx';
import {Server} from './Server.jsx';
import {Templates} from './Templates.jsx';
import {Template} from './Template.jsx';
import {Players} from './Players.jsx';
import {Stats} from './Stats.jsx';
import {Nodes} from './Nodes.jsx';
import {Schedules} from './Schedules.jsx';
import {Backups} from './Backups.jsx';
import {Groups} from './Groups.jsx';
import {Maintenance} from './Maintenance.jsx';
import {Plugins} from './Plugins.jsx';
import {CloudConsole} from './CloudConsole.jsx';
import {Crashes} from './Crashes.jsx';
import {Users} from './Users.jsx';
import {t} from '../i18n.js';

// list page, or the detail page when the route has a name: #/servers/Lobby-1
const listOrDetail = (List, Detail) => ({ params, session }) =>
  params[0] ? h(Detail, { name: params[0], key: params[0], session }) : h(List, { session });

// '' is the overview; the order here is the order in the sidebar
export const pages = {
  '': { icon: LayoutDashboard, label: 'Overview', component: Overview },
  console: { icon: Terminal, label: 'Console', component: CloudConsole, permission: 'console' },
  servers: { icon: ServerIcon, label: 'Servers', component: listOrDetail(Servers, Server) },
  templates: { icon: Layers, label: 'Templates', component: listOrDetail(Templates, Template) },
  groups: { icon: Boxes, label: 'Groups', component: Groups },
  players: { icon: UsersIcon, label: 'Players', component: Players },
  stats: { icon: BarChart3, label: 'Statistics', component: Stats },
  maintenance: { icon: Wrench, label: 'Maintenance', component: Maintenance },
  nodes: { icon: Network, label: 'Nodes', component: Nodes },
  schedules: { icon: Clock, label: 'Schedules', component: Schedules },
  backups: { icon: Archive, label: 'Backups', component: Backups },
  plugins: { icon: Puzzle, label: 'Plugins', component: Plugins },
  crashes: { icon: Bug, label: 'Crashes', component: Crashes },
  users: { icon: UserCog, label: 'Users', component: Users, permission: 'admin' },
};

export const NotFound = () => h('section', null, h('h1', null, t('Not found')), h('a', { href: '#/' }, t('Back to the overview')));
