import {arr, esc, ansiToCss, navigation, entityLink, pageUrl, readWorkspace, detailAttrs} from './workspace.js';
import {personaInfo, routineInfo, profileInfo, pageInventory} from './inventory.js';
import {ratio, key, snapshot, aggregate, quantile} from './profile-data.js';

const root = document.getElementById('profiler');
let page = navigation();
let params = new URLSearchParams(location.search);
let inventory = {}, current, baseline, rows, sequence = 0;
let windowId = 'process', inventoryError = '', metricError = '';
const sorts = new Map();
const remote = (id=windowId) => !['process','session'].includes(id);
const scope = () => ({persona:params.get('persona'),routine:params.get('routine')});
const matches = p => Object.entries(scope()).every(([id,value]) => !value || value===p[id]);
const $ = id => document.getElementById('pf-' + id);
const format = new Intl.NumberFormat(undefined,{maximumFractionDigits:1});
const compact = new Intl.NumberFormat(undefined,{notation:'compact', maximumFractionDigits:2});
const num = n => n == null ? '—' : format.format(n);
const pct = n => n == null ? '—' : num(n*100)+'%';
const time = n => n == null ? '—' : n < 1 ? num(n*1000)+' ms' : n < 60 ? num(n)+' s' :
  n < 3600 ? num(n/60)+' min' : num(n/3600)+' h';
const sum = (items,key) => items.reduce((total,item) => total+(item[key]||0),0);
const clock = ms => new Date(ms).toLocaleTimeString();
const latency = n => n === Infinity ? '>30 min' : time(n);
const cards = entries => `<div class="counts">${entries.map(([label,value]) =>
  `<div class="count"><b>${esc(value)}</b><span>${esc(label)}</span></div>`).join('')}</div>`;
const runs = n => num(n)+(n===1?' run':' runs');
const split = r => `<div class="pf-bar">${['execution','sleep'].map(k =>
  `<i class="pf-${k}" style="width:${100*(ratio(r[k],r.execution+r.sleep)||0)}%"></i>`).join('')}</div>`;
const legend = '<span class="muted"><i class="pf-key" style="background:var(--accent)"></i>Execution<i class="pf-key" style="background:#929caf"></i>Sleep</span>';

const common = [['count','Runs',num],['seconds','Total',time],['average','Mean',time],['p95','p95 ≈',latency]];
const columns = {
  steps:[...common,['input','Input',num],['output','Output',num],['tokens','Tokens',num],['meanTokens','Tokens/run',num],
    ['calls','Model calls',num],['tools','Tools',num],['failure','Failed',pct],['exhaustion','Budget',pct]],
  tools:[...common,['success','Success',pct],['failure','Failed',pct],['errors','Errors',num],
    ['request','Args B',num],['response','Result B',num]]
};
function distribution(title,values,shares=false) {
  const pairs = [...values].filter(([,n])=>n>0).sort((a,b)=>b[1]-a[1]);
  if (!pairs.length) return '';
  const total=pairs.reduce((n,[,value])=>n+value,0);
  return `<div><strong>${title}</strong><div class="pf-wrap">${pairs.map(([s,n])=>
    `<span class="pill">${esc(s)} · ${num(n)}${shares?' ('+pct(n/total)+')':''}</span>`).join('')}</div></div>`;
}
function detail(view,r) {
  const step = view === 'steps';
  const target = view === 'tools' ? 'steps' : 'tools';
  const related = view==='profiles' ? [] : [...r.related.values()].filter(o=>o.count).sort((a,b)=>b.seconds-a.seconds);
  const stats = [['Executions',num(r.count)],['Total',time(r.seconds)],['Mean',time(r.average)],
    ...[50,95,99].map(q=>['p'+q+' ≈',latency(quantile(r,q/100,remote()))]),
    [step?'Completed':'Succeeded',`${num(r.count-r.errors)} · ${pct(r.success)}`],['Failed',`${num(r.errors)} · ${pct(r.failure)}`]];
  if (step) {
    stats.push(['Budget interruptions',num(r.budget)],['Other interruptions',num(r.other)],
      ['Budget share of finished steps',pct(r.exhaustion)],
      ['Deferred summaries',num(r.deferred)],['Mean confidence',pct(ratio(r.confidence,r.reports))],
      ['Input tokens',num(r.input)],['Output tokens',num(r.output)],['Mean input',num(ratio(r.input,r.count))],
      ['Mean output',num(ratio(r.output,r.count))],['Model calls',num(r.calls)],['Model responses',num(r.responses)],
      ['Queue total',time(r.queued)],['Queue per claim',time(ratio(r.queued,r.jobs))],['Tool runs',num(r.tools)],
      ['Tools per run',num(ratio(r.tools,r.count))],['Tool success',pct(ratio(r.tools-r.toolErrors,r.tools))]);
  } else stats.push(['Argument bytes',num(r.request)],['Result text bytes',num(r.response)]);
  if (view !== 'tools') stats.push(['Proposed calls',num(r.proposals)],['Rejected calls',num(r.rejected)]);
  return `<section class="pf-detail"><div class="pf-head"><h3>${esc(r.title)}</h3>
    ${entityLink(page,view==='tools' ? {...scope(),profile:params.get('profile')} : scope(),'Close')}</div><div class="muted">${esc(r.subtitle)}</div>${cards(stats)}
    ${r.unmetered?`<p class="pf-bad">${num(r.unmetered)} missing usage fields. Token totals are partial.</p>`:''}
    ${distribution('Reported outcomes and decisions',r.results,true)}
    ${distribution('Confidence · cumulative upper bound',new Map([...r.scores].filter(([s])=>isFinite(Number(s))).map(([s,n])=>['≤ '+pct(+s),n])))}
    ${distribution('Lane · model · pass',r.lanes)}
    ${distribution(step?'Model finishes and tool rejections':'Failure and rejection reasons',r.reasons)}
    ${related.length?`<h3>${target==='steps'?'Calling steps':'Tools used'}</h3><div class="pf-scroll"><table><tbody>${related.map(o=>
      `<tr><td>${link(target,o)}<small>${esc(o.subtitle)}</small></td><td>${runs(o.count)}</td>
      <td>${time(o.seconds)}</td><td>${num(o.errors)} failed</td></tr>`).join('')}</tbody></table></div>`:''}
    <div class="muted">Percentiles use merged latency buckets. ${step?'Completion means the primitive returned. Reported results and interruptions are independent. Active steps can already have usage.':'Tool runs count executor calls. Rejections are attributed to the profile and step. Sizes measure UTF-8 bytes.'}</div></section>`;
}

function timeline() {
  if (remote()) return '<p>Use a local observation window for the recent timeline. Monitoring ranges contain aggregate measurements.</p>';
  const periods = current.periods.filter(p=>matches(p) && (windowId!=='session' || p.end>baseline.at));
  if (!periods.length) return '<p>No recorded intervals in this window.</p>';
  const start=Math.max(windowId==='session'?baseline.at:0,Math.min(...periods.map(p=>p.start)));
  const end=Math.max(current.at,start+1,...periods.map(p=>p.end));
  const tracks=new Map();
  for (const p of periods) {
    const id=key(p.persona,p.routine);
    if (!tracks.has(id)) tracks.set(id,[]);
    tracks.get(id).push(p);
  }
  return `<div class="pf-head"><h3>${clock(start)} – ${clock(end)}</h3>${legend}</div>
    ${[...tracks.values()].map(items=>{
      const {persona,routine}=items[0];
      return `<div>${entityLink('personas',{persona},nameOf('personas',persona))} ·
        ${entityLink('routines',{persona,routine},nameOf('routines',routine))}</div><div class="pf-track">${items.map(p=>{
      const from=Math.max(start,p.start);
      const label=`${p.phase} · ${clock(from)} – ${clock(p.end)} · ${time((p.end-from)/1000)}${p.live?' · active':''}`;
      return `<i class="pf-${esc(p.phase)}" title="${esc(label)}" style="left:${100*(from-start)/(end-start)}%;width:${100*(p.end-from)/(end-start)}%"></i>`;
    }).join('')}</div>`;
    }).join('')}<p class="muted">Recent local intervals, up to 2,048 completed periods plus active ones. Blank spans have no retained activity.</p>`;
}

const find = (group,id) => arr(inventory[group]).find(r=>r.id===id);
function nameOf(group,id) {
  const name=find(group,id)?.name;
  if (!name) return id;
  return arr(inventory[group]).some(r=>r.name===name && r.id!==id) ? `${name} (${id})` : name;
}
const empty = text => `<div class="empty">${esc(text)}</div>`;
const none = empty('No measurements for this selection.');
const tokenCards = list => [['Input tokens',compact.format(sum(list,'input'))],['Output tokens',compact.format(sum(list,'output'))]];
const section = (title,content,extra='') => `<section><div class="pf-head"><h2>${title}</h2>${extra}</div>${content}</section>`;
const inferenceColumns = [['jobs','Claims',num],['claimTime','Mean queue',time],['calls','Model calls',num],
  ['responses','Replies',num],['input','Input',num],['output','Output',num]];
const workColumns = [['count','Steps',num],['tools','Tools',num],['calls','Model calls',num],['input','Input',num],['output','Output',num]];
columns.people = [['execution','Execution',time],['sleep','Sleep',time],['sleepShare','Sleep %',pct],...workColumns];
columns.personRoutines = columns.people;
columns.routines = [['seconds','Step time',time],...workColumns,['failure','Failed',pct],['exhaustion','Budget',pct]];
columns.profiles = [...columns.tools,['proposals','Proposed',num],['rejected','Rejected',num]];

// Configured entities remain inspectable before their first measurement.
function configured(group,list) {
  const byId = new Map(list.map(r=>[r.id,r]));
  for (const item of arr(inventory[group])) if (!byId.has(item.id)) byId.set(item.id,{id:item.id});
  return [...byId.values()].map(r=>({...r,title:nameOf(group,r.id),subtitle:group==='toolProfiles'?'':r.id}));
}

function link(type,r) {
  if (type==='people') {
    const person=find('personas',r.id);
    return `<span class="persona-dot" style="background:${ansiToCss(person?.color)}"></span> ` +
      entityLink('personas',{...scope(),persona:r.id},r.title);
  }
  if (type==='routines' || type==='personRoutines') return entityLink('routines',{...scope(),routine:r.id},r.title);
  if (type==='profiles') return entityLink('tools',{...scope(),profile:r.id},r.title);
  if (type==='steps') {
    const [persona,routine,primitive,step] = JSON.parse(r.id);
    return entityLink('routines',{persona,routine,primitive,step},r.title);
  }
  const [profile,server,tool] = JSON.parse(r.id);
  return entityLink('tools',{...scope(),profile,server,tool},r.title);
}

function table(type,list,label,initial) {
  if (!list.length) return none;
  const {field,desc} = sorts.get(type) || {field:initial,desc:true};
  const ranked=[...list].sort((a,b)=>{
    const x=a[field],y=b[field];
    if (x==null || y==null) return Number(x==null)-Number(y==null);
    return (desc?-1:1)*(typeof x==='string'?x.localeCompare(y):x-y) || a.title.localeCompare(b.title);
  });
  const fields=[['title',label],...columns[type]];
  return `<div class="pf-scroll" data-table="${type}"><table aria-label="${label} metrics"><thead><tr>${fields.map(([k,name])=>
    `<th ${field===k?`aria-sort="${desc?'descending':'ascending'}"`:''}><button data-sort="${k}">${name}${k===field?(desc?' ↓':' ↑'):''}</button></th>`).join('')}</tr></thead>
    <tbody>${ranked.map(r=>`<tr><td>${link(type,r)}${r.subtitle?`<small>${esc(r.subtitle)}</small>`:''}</td>`+
      columns[type].map(([k,,fmt])=>`<td class="${r[k]&&['failure','exhaustion','errors','rejected'].includes(k)?'pf-bad':''}">${fmt(r[k])}${k==='sleepShare' && r[k]!=null?split(r):''}</td>`).join('')+'</tr>').join('')}</tbody></table></div>`;
}

function workload() {
  const p=rows.people;
  if (!p.length) return none;
  if (page==='routines') return cards([['Steps',num(sum(p,'count'))],['Step time',time(sum(p,'seconds'))],
    ['Model calls',num(sum(p,'calls'))],['Tool runs',num(sum(p,'tools'))],...tokenCards(p),
    ['Failed steps',num(sum(p,'errors'))],['Budget stops',num(sum(p,'budget'))]]);
  return cards([['Steps',num(sum(p,'count'))],['Tool runs',num(sum(p,'tools'))],...tokenCards(p),
    ['Execution',time(sum(p,'execution'))],['Sleep',time(sum(p,'sleep'))]]);
}

function personasPage() {
  const id=params.get('persona'), person=find('personas',id);
  const comparison = id
    ? section('Time by routine',table('personRoutines',rows.routines.map(r=>({...r,title:nameOf('routines',r.id)})),'Routine','execution'),legend)
    : section('Time by persona',table('people',configured('personas',rows.people),'Persona','execution'),legend);
  return workload() + (person ? personaInfo(person) : '') + comparison +
    section('Activity timeline',timeline()) +
    '<div class="muted">Execution includes inference, queueing and tools. Sleep measures Camel delays. Concurrent personas can overlap.</div>';
}

function routinesPage() {
  const {persona,routine}=scope(), definition=find('routines',routine);
  const steps=rows.steps.filter(s=>!params.get('primitive') || s.group===params.get('primitive'));
  const selected=steps.find(s=>s.id===key(persona,routine,params.get('primitive'),params.get('step')));
  const stepDetail=params.has('step') ? (selected ? detail('steps',selected) : none) : '';
  const comparison = routine ? (definition ? routineInfo(definition,persona) : '') :
    section('Routines',table('routines',configured('routines',rows.routines),'Routine','seconds'));
  const primitives=[...new Set(rows.steps.map(r=>r.group))].sort();
  const links = routine ? `<div class="row">${entityLink('personas',scope(),'Persona time ↗')}
    ${entityLink('inference-lanes',scope(),'Lane usage ↗')} ${entityLink('tools',scope(),'Tool usage ↗')}</div>` : '';
  return workload()+links+stepDetail+comparison+
    section('Steps',table('steps',steps,'Step','seconds'),picker('primitive','All primitives',primitives))+
    '<div class="muted">Step time includes tools and inference. Calls and tokens appear as they arrive. Runs and durations appear when the step ends.</div>';
}

function laneCard(lane) {
  const config=find('inferenceLanes',lane.id);
  const passes=lane.passes || [];
  const breakdown = passes.length ? `<div class="pf-scroll"><table aria-label="Passes on ${esc(lane.id)}">
    <thead><tr><th>Pass / model</th>${inferenceColumns.map(([,label])=>`<th>${label}</th>`).join('')}</tr></thead>
    <tbody>${passes.sort((a,b)=>b.calls-a.calls).map(p=>`<tr><td>${esc(p.title)}<small>${esc(p.subtitle)}</small></td>
      ${inferenceColumns.map(([k,,fmt])=>`<td>${fmt(p[k])}</td>`).join('')}</tr>`).join('')}</tbody></table></div>` : '';
  return `<section class="lane"><div class="pf-head"><h3>${esc(lane.id)}</h3>
    ${config ? `<span class="pill">Parallelism · ${esc(config.parallelism)}</span>` : ''}</div>
    ${passes.length ? cards([['Model calls',num(lane.calls)],['Replies',num(lane.responses)],...tokenCards([lane]),
      ['Claims',num(lane.jobs)],['Mean queue',time(lane.claimTime)],['Queue total',time(lane.queued)]]) : none}
    ${breakdown}${passes.length ? distribution('Model finishes',lane.reasons,true) : ''}</section>`;
}

function lanesPage() {
  const list=configured('inferenceLanes',rows.lanes).filter(l=>!params.get('lane') || l.id===params.get('lane'));
  return '<div class="muted">Queue time runs from request to worker claim. Parallelism is configured capacity.</div>'+
    (list.map(laneCard).join('') || none);
}

function toolsPage() {
  const profile=params.get('profile'), config=find('toolProfiles',profile);
  const selected=rows.tools.find(r=>r.id===key(profile,params.get('server'),params.get('tool')));
  const list=rows.profiles, count=sum(list,'count'), failures=sum(list,'errors');
  const totals = list.length ? cards([['Executions',num(count)],['Failed',num(failures)],['Success',pct(ratio(count-failures,count))],
    ['Executor time',time(sum(list,'seconds'))],['Proposed',num(sum(list,'proposals'))],['Rejected',num(sum(list,'rejected'))]]) : none;
  const group=params.get('show') || 'tools';
  const links=[['tools','Tools'],['profiles','Tool profiles'],['servers','MCP servers']].map(([id,name])=>
    `<a ${group===id?'aria-current="page"':''} href="${esc(pageUrl('tools',{...scope(),show:id}))}">${name}</a>`).join('');
  const tabs=`<div class="pf-tabs">${links}</div>`;
  if (group==='servers') return totals+tabs;
  if (group==='profiles') return totals+tabs+section('Tool profiles',table('profiles',configured('toolProfiles',list),'Profile','seconds'));
  const profileDetail = config ? `<details ${detailAttrs('profile:'+profile)}><summary>Profile configuration · ${esc(profile)}</summary>${profileInfo(config)}</details>` : '';
  const breakdown = params.has('tool') ? (selected ? detail('tools',selected) : none) :
    profile && list.length ? detail('profiles',list[0]) : '';
  return (profile ? '' : totals) + tabs + profileDetail + breakdown +
    section('Tools',table('tools',rows.tools,'Tool','seconds'))+
    '<div class="muted">Executions count admitted attempts. Proposals and rejections are measured separately per profile. Select a tool for its calling steps.</div>';
}

function picker(id,label,values,group) {
  const selected=params.get(id);
  const options = [...new Set([...values,selected].filter(Boolean))].sort();
  return `<select id="pf-${id}" data-filter="${id}" aria-label="${label}">
    <option value="">${label}</option>${options.map(k=>
      `<option value="${esc(k)}" ${k===selected?'selected':''}>${esc(group?nameOf(group,k):k)}</option>`).join('')}</select>`;
}

function filters() {
  const choices=(id,title,group) => picker(id,title,[...arr(inventory[group]).map(r=>r.id),...current.ids[id]],group);
  return choices('persona','All personas','personas') + choices('routine','All routines','routines') +
    (page==='inference-lanes' ? choices('lane','All lanes','inferenceLanes') : '') +
    (page==='tools' && !['profiles','servers'].includes(params.get('show')) ? choices('profile','All profiles','toolProfiles') : '');
}

const pages = {personas:personasPage, routines:routinesPage, 'inference-lanes':lanesPage, tools:toolsPage};

function render(keepPosition=false, reloadInventory=false) {
  const title = document.title.split(' · ')[0];
  const state = remote() ? 'Monitoring · estimated increases' : windowId==='session' && baseline ?
    'Local changes since '+clock(baseline.at) : 'Local process · all runs';
  const previous = new Map();
  if (keepPosition) {
    for (const el of root.querySelectorAll('.pf-scroll')) {
      previous.set(el.querySelector('table').ariaLabel,[el.scrollLeft,el.scrollTop]);
    }
  }
  const windows = [['process','Since startup'],['session','Since opening']];
  if (current.history || remote()) for (const w of ['15m','1h','6h','24h']) windows.push([w,'Monitoring · '+w]);
  rows=aggregate(current,{...scope(),profile:params.get('profile'),lane:params.get('lane')},windowId==='session'?baseline:null,remote());
  const unmetered=sum(page==='inference-lanes'?rows.lanes:rows.people,'unmetered');
  const warning=unmetered && page!=='tools' ? `${num(unmetered)} missing usage fields. Token totals are partial.` : '';
  root.setAttribute('aria-label',title);
  $('metrics').innerHTML = `<div class="page-head">
    <div><h1>${esc(title)}</h1><div id="pf-state" class="muted" role="status">${esc(state)}${current.at?' · '+clock(current.at):''}</div></div>
    <div class="row">${filters()}<select id="pf-window" aria-label="Observation window">
      ${windows.map(([id,label])=>`<option value="${id}" ${windowId===id?'selected':''}>${label}</option>`).join('')}
    </select><button id="pf-refresh">Refresh</button></div>
    </div>
    ${[inventoryError,metricError,warning].filter(Boolean).map(msg=>`<p role="alert" class="pf-bad">${esc(msg)}</p>`).join('')}
    <div id="pf-view">${pages[page]()}</div>`;
  // Leave expanded definitions and keyboard focus intact during metric updates.
  if (!keepPosition || reloadInventory) {
    $('inventory').innerHTML = inventoryError ? '' : pageInventory(page, inventory, params);
  }
  for (const el of root.querySelectorAll('.pf-scroll')) {
    const pos=previous.get(el.querySelector('table').ariaLabel);
    if (pos) el.scrollTo(...pos);
  }
}

function measurements(data) {
  const ids={persona:new Set(),routine:new Set(),profile:new Set(),lane:new Set()};
  for (const {labels} of data.samples) {
    for (const id of Object.keys(ids)) if (labels[id]) ids[id].add(labels[id]);
  }
  return {...snapshot(data),history:data.history,ids};
}

async function readMetrics(requested) {
  const response=await fetch('/workspace/profile?window='+(remote(requested)?requested:'process'), {cache:'no-store'});
  if (!response.ok) throw new Error(`Profile request failed (${response.status})`);
  const data=await response.json();
  if (data.error) throw new Error(data.error);
  return measurements(data);
}

async function refresh(reloadInventory=false,requested=windowId) {
  const ticket=++sequence;
  if ($('refresh')) $('refresh').disabled=true;
  const [view,stats] = await Promise.allSettled([reloadInventory ? readWorkspace() : inventory,readMetrics(requested)]);
  if (ticket!==sequence) return;
  windowId=requested;
  if (reloadInventory) {
    inventoryError=view.status==='rejected'?view.reason.message:'';
    if (!inventoryError) inventory=view.value;
  }
  metricError=stats.status==='rejected'?stats.reason.message:'';
  const restarted = !remote() && !metricError && baseline && baseline.start!==stats.value.start;
  if (metricError) current=measurements({samples:[],periods:[],history:current?.history});
  else {
    current=stats.value;
    if (!remote() && (!baseline || restarted)) baseline=current;
  }
  render(true, reloadInventory);
  if (restarted) refresh(true);
}

// Each page is independently loadable. Keep the observation baseline in memory
// across ordinary navigation between profiler pages, including Back and Forward.
function navigate(url) {
  if (url) history.pushState(null,'',url);
  params=new URLSearchParams(location.search);
  page=navigation();
  render();
  if (url) window.scrollTo(0,0);
}

window.addEventListener('popstate',()=>{ if (current) navigate(); });
document.addEventListener('click',event=>{
  const a=event.target.closest('a');
  if (a && current && !event.defaultPrevented && event.button===0 && !event.metaKey && !event.ctrlKey &&
      !event.shiftKey && !event.altKey && a.origin===location.origin && Object.keys(pages).some(id=>pageUrl(id)===a.pathname)) {
    event.preventDefault();
    navigate(a.href);
    return;
  }
  const button=event.target.closest('button');
  if (!button) return;
  if (button.id==='pf-refresh') refresh(true);
  if (button.dataset.sort) {
    const type=button.closest('[data-table]').dataset.table;
    const field=button.dataset.sort;
    const desc=button.closest('th').getAttribute('aria-sort')!=='descending' && (field!=='title' || sorts.get(type)?.field===field);
    sorts.set(type,{field,desc});
    render(true);
    root.querySelector(`[data-table="${type}"] [data-sort="${field}"]`)?.focus({preventScroll:true});
  }
});
root.addEventListener('change',e=>{
  const id=e.target.dataset.filter;
  if (id) {
    const next=Object.fromEntries(params);
    delete next.step;
    delete next.tool;
    delete next.server;
    next[id]=e.target.value;
    navigate(pageUrl(page,next));
  } else if (e.target.id==='pf-window') {
    $('view').replaceChildren();
    $('state').textContent='Loading measurements…';
    refresh(false,e.target.value);
  }
});
refresh(true);
setInterval(()=>{
  if (!document.hidden && !$('refresh')?.disabled && !remote()) refresh(Boolean(inventoryError));
},15000);
