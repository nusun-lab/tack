(() => {
  'use strict';
  const $ = id => document.getElementById('pf-' + id);
  const format = new Intl.NumberFormat(undefined,{maximumFractionDigits:1});
  const compact = new Intl.NumberFormat(undefined,{notation:'compact', maximumFractionDigits:2});
  const num = n => n == null ? '—' : format.format(n);
  const pct = n => n == null ? '—' : num(n*100)+'%';
  const time = n => n == null ? '—' : n < 1 ? num(n*1000)+' ms' : n < 60 ? num(n)+' s' :
    n < 3600 ? num(n/60)+' min' : num(n/3600)+' h';
  const ratio = (n,d) => d ? n/d : null;
  const sum = (items,key) => items.reduce((total,item) => total+(item[key]||0),0);
  const key = (...values) => JSON.stringify(values);
  const clock = ms => new Date(ms).toLocaleTimeString();
  const controls = ['persona','routine'];
  let current, baseline, view = 'overview', selected, rows, sequence = 0;
  let sort = 'seconds', descending = true, filter = '';
  const history = () => !['process','session'].includes($('window').value);
  const matches = labels => controls.every(id => !$(id).value || labels[id] === $(id).value);
  const fields = {
    step_duration_seconds_count:'count', step_duration_seconds_sum:'seconds',
    tool_duration_seconds_count:'count', tool_duration_seconds_sum:'seconds',
    step_failures_total:'errors', tool_failures_total:'errors', step_deferred_total:'deferred',
    model_calls_total:'calls', model_responses_total:'responses',
    tool_proposals_total:'proposals', tool_rejections_total:'rejected',
    inference_queue_seconds_sum:'queued', inference_queue_seconds_count:'jobs',
    step_confidence_sum:'confidence', step_confidence_count:'reports'
  };

  function samples(data) {
    const items = data.samples.slice();
    // Exported persona timers contain closed intervals. Add each open interval once.
    for (const {live,start,end,phase,persona,routine} of data.periods) {
      if (live) items.push({metric:'tack_persona_time_seconds_sum',labels:{persona,routine,phase},value:(end-start)/1000});
    }
    const totals = new Map();
    for (const {metric,labels,value} of items) {
      const id = key(metric,Object.entries(labels).sort());
      const prior = totals.get(id);
      if (prior) prior.value += value;
      else totals.set(id,{metric:metric.slice(5),labels,value});
    }
    return totals;
  }

  const bucket = (map,id,amount) => map.set(id,(map.get(id)||0)+amount);
  function row(map,id,title,subtitle) {
    if (!map.has(id)) map.set(id,{id,title,subtitle,count:0,seconds:0,errors:0,budget:0,other:0,calls:0,responses:0,
      input:0,output:0,tools:0,toolErrors:0,request:0,response:0,queued:0,jobs:0,deferred:0,
      proposals:0,rejected:0,reports:0,confidence:0,execution:0,sleep:0,unmetered:0,
      histogram:new Map(),scores:new Map(),results:new Map(),reasons:new Map(),lanes:new Map(),related:new Map()});
    return map.get(id);
  }
  function add(r,metric,l,v) {
    if (fields[metric]) r[fields[metric]] += v;
    if (metric.endsWith('duration_seconds_bucket')) bucket(r.histogram,l.le,v);
    if (metric === 'step_confidence_bucket') bucket(r.scores,l.le,v);
    if (metric === 'step_results_total') bucket(r.results,l.result,v);
    if (metric === 'step_interruptions_total') r[l.reason === 'budget' ? 'budget' : 'other'] += v;
    if (metric === 'tool_failures_total' || metric === 'tool_rejections_total') bucket(r.reasons,l.reason,v);
    if (metric === 'tool_bytes_total' || metric === 'model_tokens_total') r[l.direction] += v;
    if (metric === 'model_unmetered_total') r.unmetered += v;
    if (metric === 'model_calls_total') bucket(r.lanes,`${l.lane} · ${l.model} · ${l.pass}`,v);
    if (metric === 'model_responses_total') bucket(r.reasons,l.finish,v);
    if (metric === 'persona_time_seconds_sum') r[l.phase] += v;
  }

  function aggregate() {
    const steps = new Map(), tools = new Map(), profiles = new Map(), people = new Map();
    for (const [id,s] of current.items) {
      const {metric,labels:l} = s;
      if (!matches(l)) continue;
      const v = $('window').value === 'session' ? Math.max(0,s.value-(baseline.items.get(id)?.value||0)) : s.value;
      const owner = row(people,key(l.persona,l.routine),l.persona,l.routine);
      if (!l.step) { add(owner,metric,l,v); continue; }
      const step = row(steps,key(l.persona,l.routine,l.primitive,l.step),l.step,`${l.primitive} · ${l.persona} · ${l.routine}`);
      step.group = l.primitive;
      if (l.tool) {
        const tool = row(tools,key(l.profile,l.server,l.tool),l.tool,`${l.server} · ${l.profile}`);
        tool.group = l.profile;
        const profile = row(profiles,l.profile,l.profile,'');
        add(tool,metric,l,v);
        add(profile,metric,l,v);
        add(row(step.related,tool.id,tool.title,tool.subtitle),metric,l,v);
        add(row(tool.related,step.id,step.title,step.subtitle),metric,l,v);
        add(row(profile.related,tool.id,tool.title,tool.subtitle),metric,l,v);
        if (metric === 'tool_duration_seconds_count') { step.tools += v; owner.tools += v; }
        if (metric === 'tool_failures_total') step.toolErrors += v;
      } else {
        add(step,metric,l,v);
        add(owner,metric,l,v);
        if (l.profile) add(row(profiles,l.profile,l.profile,''),metric,l,v);
      }
    }
    for (const map of [steps,tools,profiles,people]) for (const [id,r] of map) {
      if (!(r.count || r.calls || r.tools || r.proposals || r.rejected || r.sleep || r.execution || r.jobs)) map.delete(id);
      r.average = ratio(r.seconds,r.count);
      r.tokens = r.input + r.output;
      r.meanTokens = ratio(r.tokens,r.count);
      r.failure = ratio(r.errors,r.count);
      r.exhaustion = ratio(r.budget,r.count);
      r.success = ratio(r.count-r.errors,r.count);
      r.p95 = quantile(r,0.95);
    }
    return {steps:[...steps.values()], tools:[...tools.values()], profiles:[...profiles.values()], people:[...people.values()]};
  }

  // Merge cumulative SLO buckets before interpolating the quantile.
  function quantile(r,q) {
    if (!r.count) return null;
    if (!history() && r.count===1) return r.seconds;
    const target = r.count*q;
    let lo=0, before=0;
    for (const [edge,count] of [...r.histogram].map(([k,n])=>[Number(k),n]).filter(([k])=>isFinite(k)).sort((a,b)=>a[0]-b[0])) {
      if (count >= target && count > before) return lo+(edge-lo)*(target-before)/(count-before);
      lo=edge; before=count;
    }
    return lo ? Infinity : null;
  }
  const latency = n => n === Infinity ? '>30 min' : time(n);
  const cards = entries => `<div class="counts">${entries.map(([label,value]) =>
    `<div class="count"><b>${esc(value)}</b><span>${esc(label)}</span></div>`).join('')}</div>`;
  const runs = n => num(n)+(n===1?' run':' runs');
  const link = (tab,r) => `<button class="pf-link" data-open="${tab}" data-key="${esc(r.id)}">${esc(r.title)}</button>`;
  const bar = (a,b) => `<div class="pf-bar"><i style="width:${100*(ratio(a,b)||0)}%"></i></div>`;
  const split = r => `<div class="pf-bar">${['execution','sleep'].map(k =>
    `<i class="pf-${k}" style="width:${100*(ratio(r[k],r.execution+r.sleep)||0)}%"></i>`).join('')}</div>`;
  const legend = '<span class="muted"><i class="pf-key" style="background:var(--accent)"></i>Execution<i class="pf-key" style="background:#929caf"></i>Sleep</span>';
  function top(tab,title) {
    const list = [...rows[tab]].filter(r=>r.count).sort((a,b) => b.seconds-a.seconds).slice(0,5);
    return `<div class="pf-block"><div class="pf-head"><h3>${title}</h3><button class="pf-link" data-tab="${tab}">View all →</button></div>` +
      (list.length ? list.map(r=>`<div class="pf-ranking"><div class="pf-head">${link(tab,r)}
        <span>${time(r.seconds)}</span></div><small class="muted">${esc(r.subtitle)} · ${runs(r.count)}</small>
        ${bar(r.seconds,list[0].seconds)}</div>`).join('') : '<p class="muted">No completed executions</p>') + '</div>';
  }
  function overview() {
    const p = rows.people;
    return cards([['Steps',num(sum(p,'count'))],['Tools',num(sum(p,'tools'))],['Input tokens',compact.format(sum(p,'input'))],
      ['Output tokens',compact.format(sum(p,'output'))],['Execution',time(sum(p,'execution'))],['Sleep',time(sum(p,'sleep'))]]) +
      `<div class="pf-pair">${top('steps','Steps by total time')}${top('tools','Tools by total time')}</div>
      <div class="pf-head"><h3>Persona time</h3>${legend}</div>
      <div class="pf-scroll"><table><thead><tr>${['Persona / routine','Time allocation','Execution','Sleep','Steps','Tools','Input','Output'].map(s=>`<th style="padding:.55rem">${s}</th>`).join('')}</tr></thead>
      <tbody>${p.map(r=>`<tr><td>${esc(r.title)}<small>${esc(r.subtitle)}</small></td><td>${split(r)}</td>
        <td>${time(r.execution)}</td><td>${time(r.sleep)}</td>${[r.count,r.tools,r.input,r.output].map(n=>`<td>${num(n)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>
      <div class="muted">Execution includes inference, queueing, tools and other route work. Sleep measures Camel delays. Concurrent personas overlap. Step and tool times are inclusive.</div>`;
  }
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
  function detail(r) {
    const step = view === 'steps';
    const target = view === 'tools' ? 'steps' : 'tools';
    const related = [...r.related.values()].filter(o=>o.count).sort((a,b)=>b.seconds-a.seconds);
    const stats = [['Executions',num(r.count)],['Total',time(r.seconds)],['Mean',time(r.average)],
      ...[50,95,99].map(q=>['p'+q+' ≈',latency(quantile(r,q/100))]),
      [step?'Completed':'Succeeded',`${num(r.count-r.errors)} · ${pct(r.success)}`],['Failed',`${num(r.errors)} · ${pct(r.failure)}`]];
    if (step) {
      stats.push(['Budget interruptions',`${num(r.budget)} · ${pct(r.exhaustion)}`],['Other interruptions',num(r.other)],
        ['Deferred summaries',num(r.deferred)],['Mean confidence',pct(ratio(r.confidence,r.reports))],
        ['Input tokens',num(r.input)],['Output tokens',num(r.output)],['Mean input',num(ratio(r.input,r.count))],
        ['Mean output',num(ratio(r.output,r.count))],['Model calls',num(r.calls)],['Model responses',num(r.responses)],
        ['Queue total',time(r.queued)],['Queue per claim',time(ratio(r.queued,r.jobs))],['Tool runs',num(r.tools)],
        ['Tools per run',num(ratio(r.tools,r.count))],['Tool success',pct(ratio(r.tools-r.toolErrors,r.tools))]);
    } else stats.push(['Argument bytes',num(r.request)],['Result text bytes',num(r.response)]);
    if (view !== 'tools') stats.push(['Proposed calls',num(r.proposals)],['Rejected calls',num(r.rejected)]);
    return `<section class="pf-detail pf-block"><div class="pf-head"><h3>${esc(r.title)}</h3>
      <button data-close>Close</button></div><div class="muted">${esc(r.subtitle)}</div>${cards(stats)}
      ${r.unmetered?`<p class="pf-bad">${num(r.unmetered)} missing usage fields. Token totals are partial.</p>`:''}
      ${distribution('Reported outcomes and decisions',r.results,true)}
      ${distribution('Confidence · cumulative upper bound',new Map([...r.scores].filter(([s])=>isFinite(Number(s))).map(([s,n])=>['≤ '+pct(+s),n])))}
      ${distribution('Lane · model · pass',r.lanes)}
      ${distribution(step?'Model finishes and tool rejections':'Failure and rejection reasons',r.reasons)}
      ${related.length?`<h3>${target==='steps'?'Calling steps':'Tools used'}</h3><div class="pf-scroll"><table><tbody>${related.map(o=>
        `<tr><td>${link(target,o)}<small>${esc(o.subtitle)}</small></td><td>${runs(o.count)}</td>
        <td>${time(o.seconds)}</td><td>${num(o.errors)} failed</td></tr>`).join('')}</tbody></table></div>`:''}
      <div class="muted">Percentiles use merged latency buckets. ${step?'Completion means the primitive returned. Reported results and interruptions are independent. Active steps can already have usage.':'Tool runs count executor calls. Rejections are attributed to the profile and step. Sizes are UTF-8 bytes, not tokens.'}</div></section>`;
  }
  function ranking() {
    const list = rows[view], step = view === 'steps', tool = view === 'tools';
    const fields = [['title',step?'Step':tool?'Tool':'Profile'],...columns[step?'steps':'tools']];
    const options = [...new Set(list.map(r=>r.group))].sort();
    if (!options.includes(filter)) filter='';
    const subset = list.filter(r=>!filter || r.group===filter);
    subset.sort((a,b)=>{
      const x=a[sort],y=b[sort];
      if (x==null || y==null) return Number(x==null)-Number(y==null);
      return (descending?-1:1)*(typeof x==='string'?x.localeCompare(y):x-y) || a.title.localeCompare(b.title);
    });
    const chosen = subset.find(r=>r.id===selected);
    return `<div class="pf-head"><span class="muted">${num(subset.length)} entries · Select a name for details</span>
      ${view==='profiles'?'':`<select id="pf-group" aria-label="Narrow results"><option value="">All ${step?'primitives':'profiles'}</option>
        ${options.map(v=>`<option ${filter===v?'selected':''}>${esc(v)}</option>`).join('')}</select>`}</div>
      ${chosen?detail(chosen):''}<div class="pf-scroll"><table><thead><tr>${fields.map(([k,label])=>
        `<th ${sort===k?`aria-sort="${descending?'descending':'ascending'}"`:''}><button data-sort="${k}">${label}${k===sort?(descending?' ↓':' ↑'):''}</button></th>`).join('')}</tr></thead>
      <tbody>${subset.map(r=>`<tr><td>${link(view,r)}<small>${esc(r.subtitle)}</small></td>`+
        fields.slice(1).map(([k,,fmt])=>`<td class="${r[k]&&['failure','exhaustion','errors'].includes(k)?'pf-bad':''}">${fmt(r[k])}</td>`).join('')+'</tr>').join('')}</tbody></table></div>`;
  }
  function timeline() {
    if (history()) return '<p>Use a local observation window for the recent timeline. Monitoring ranges contain aggregate measurements.</p>';
    const periods = current.periods.filter(p=>matches(p) && ($('window').value!=='session' || p.end>baseline.at));
    if (!periods.length) return '<p>No recorded intervals in this window.</p>';
    const start=Math.max($('window').value==='session'?baseline.at:0,Math.min(...periods.map(p=>p.start)));
    const end=Math.max(current.at,start+1,...periods.map(p=>p.end));
    const tracks=new Map();
    for (const p of periods) {
      const name=`${p.persona} · ${p.routine}`;
      if (!tracks.has(name)) tracks.set(name,[]);
      tracks.get(name).push(p);
    }
    return `<div class="pf-head"><h3>${clock(start)} – ${clock(end)}</h3>${legend}</div>
      ${[...tracks].map(([title,items])=>`<div>${esc(title)}</div><div class="pf-track">${items.map(p=>{
        const from=Math.max(start,p.start);
        const label=`${p.phase} · ${clock(from)} – ${clock(p.end)} · ${time((p.end-from)/1000)}${p.live?' · active':''}`;
        return `<i class="pf-${esc(p.phase)}" title="${esc(label)}" style="left:${100*(from-start)/(end-start)}%;width:${100*(p.end-from)/(end-start)}%"></i>`;
      }).join('')}</div>`).join('')}<p class="muted">Recent local intervals, up to 2,048 completed periods plus active ones. Blank spans have no retained activity.</p>`;
  }
  function render(keepScroll=false) {
    if (!current) return;
    rows=aggregate();
    const visible=$('view');
    const old=keepScroll?[...visible.querySelectorAll('.pf-scroll')].map(el=>[el.scrollLeft,el.scrollTop]):[];
    $('tabs').querySelectorAll('[data-tab]').forEach(el=>el.setAttribute('aria-pressed',el.dataset.tab===view));
    visible.innerHTML=view==='timeline'?timeline():!rows.people.length?'<p class="muted">No measurements for this selection.</p>':
      view==='overview'?overview():ranking();
    visible.querySelectorAll('.pf-scroll').forEach((el,i)=>{if(old[i]) el.scrollTo(...old[i]);});
  }
  function choices(id,data) {
    const el=$(id), previous=el.value;
    const keys=[...new Set([...data.samples.map(s=>s.labels),...data.periods].map(l=>l[id]).filter(Boolean))].sort();
    if(previous && !keys.includes(previous)) keys.push(previous);
    el.replaceChildren(el.options[0],...keys.map(k=>new Option(k,k)));
    el.value=previous;
  }
  async function refresh() {
    const ticket=++sequence;
    const remote=history(), windowId=remote?$('window').value:'process';
    $('refresh').disabled=true;
    try {
      const resp=await fetch('/workspace/profile?window='+encodeURIComponent(windowId),{cache:'no-store'});
      if (!resp.ok) throw new Error(`Profile request failed (${resp.status})`);
      const data=await resp.json();
      if (ticket!==sequence) return;
      if (data.error) throw new Error(data.error);
      if (data.history && $('window').options.length===2) {
        for(const w of ['15m','1h','6h','24h']) $('window').add(new Option('Monitoring · '+w,w));
      }
      current={items:samples(data),periods:data.periods,at:data.at};
      if (!remote && (!baseline || baseline.start!==data.start)) baseline={...current,start:data.start};
      for (const id of controls) choices(id,data);
      $('state').textContent=(remote?'Monitoring · estimated increases':$('window').value==='session'?
        'Local changes since '+clock(baseline.at):'Local process · all runs')+' · '+clock(data.at);
      render(true);
    } catch(e) {
      if (ticket!==sequence) return;
      current=null;
      $('state').textContent=e.message;
      $('view').replaceChildren();
    } finally {
      if(ticket===sequence) $('refresh').disabled=false;
    }
  }
  document.getElementById('profiler').addEventListener('click',e=>{
    const button=e.target.closest('button');
    if (!button) return;
    const {sort:field,open,key,tab}=button.dataset;
    if (field) {
      descending=field===sort?!descending:field!=='title';
      sort=field;
    } else if (open || tab) {
      if (view!==(open||tab)) { sort='seconds'; descending=true; filter=''; }
      view=open||tab;
      selected=open?key:null;
    } else if (button.hasAttribute('data-close')) selected=null;
    else return;
    render(Boolean(field));
    if (open) $('view').querySelector('.pf-detail')?.scrollIntoView({block:'nearest'});
  });
  $('view').addEventListener('change',e=>{
    if (e.target.id==='pf-group') { filter=e.target.value; selected=null; render(); }
  });
  for(const id of controls) $(id).addEventListener('change',()=>{selected=null; filter=''; render();});
  $('window').addEventListener('change',()=>{
    current=null; $('view').replaceChildren(); $('state').textContent='Loading measurements…'; refresh();
  });
  $('refresh').addEventListener('click',refresh);
  refresh();
  setInterval(()=>{
    if (!document.hidden && !$('refresh').disabled && !history() &&
        document.getElementById('profiler').getBoundingClientRect().top<innerHeight) refresh();
  },15000);
})();
