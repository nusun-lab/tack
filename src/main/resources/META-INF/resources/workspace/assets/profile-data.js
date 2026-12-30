export const ratio = (n,d) => d ? n/d : null;
export const key = (...values) => JSON.stringify(values);
const fields = {
  step_duration_seconds_count:'count', step_duration_seconds_sum:'seconds',
  tool_duration_seconds_count:'count', tool_duration_seconds_sum:'seconds',
  step_failures_total:'errors', tool_failures_total:'errors', step_deferred_total:'deferred',
  model_calls_total:'calls', model_responses_total:'responses',
  tool_proposals_total:'proposals', tool_rejections_total:'rejected',
  inference_queue_seconds_sum:'queued', inference_queue_seconds_count:'jobs',
  step_confidence_sum:'confidence', step_confidence_count:'reports'
};

export function snapshot(data) {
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
  return {items:totals, periods:data.periods, at:data.at, start:data.start};
}

const bucket = (map,id,amount) => map.set(id,(map.get(id)||0)+amount);
function row(map,id,title,subtitle) {
  if (!map.has(id)) map.set(id,{id,title,subtitle,count:0,seconds:0,errors:0,budget:0,exits:0,budgetExits:0,other:0,calls:0,responses:0,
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
  if (metric === 'step_exits_total') {
    r.exits += v;
    if (l.reason === 'budget') r.budgetExits += v;
  }
  if (metric === 'step_interruptions_total') r[l.reason === 'budget' ? 'budget' : 'other'] += v;
  if (metric === 'tool_failures_total' || metric === 'tool_rejections_total') bucket(r.reasons,l.reason,v);
  if (metric === 'tool_bytes_total' || metric === 'model_tokens_total') r[l.direction] += v;
  if (metric === 'model_unmetered_total') r.unmetered += v;
  if (metric === 'model_calls_total') bucket(r.lanes,`${l.lane} · ${l.model} · ${l.pass}`,v);
  if (metric === 'model_responses_total') bucket(r.reasons,l.finish,v);
  if (metric === 'persona_time_seconds_sum') r[l.phase] += v;
}

// Merge cumulative SLO buckets before interpolating the quantile.
export function quantile(r,q,remote=false) {
  if (!r.count) return null;
  if (!remote && r.count===1) return r.seconds;
  const target = r.count*q;
  let lo=0, before=0;
  for (const [edge,count] of [...r.histogram].map(([k,n])=>[Number(k),n]).filter(([k])=>isFinite(k)).sort((a,b)=>a[0]-b[0])) {
    if (count >= target && count > before) return lo+(edge-lo)*(target-before)/(count-before);
    lo=edge; before=count;
  }
  return lo ? Infinity : null;
}

// Step totals include calls and usage as they arrive, even before the timer closes.
// Tool timers have their own count and duration and must never inflate step totals.
function addWork(r,metric,labels,value) {
  if (labels.tool) {
    if (metric === 'tool_duration_seconds_count') r.tools += value;
    if (metric === 'tool_failures_total') r.toolErrors += value;
  } else add(r,metric,labels,value);
}

function finish(r,remote) {
  r.average = ratio(r.seconds,r.count);
  r.tokens = r.input + r.output;
  r.meanTokens = ratio(r.tokens,r.count);
  r.failure = ratio(r.errors,r.count);
  r.exhaustion = ratio(r.budgetExits,r.exits);
  r.success = ratio(r.count-r.errors,r.count);
  r.p95 = quantile(r,0.95,remote);
  r.sleepShare = ratio(r.sleep,r.execution+r.sleep);
  r.claimTime = ratio(r.queued,r.jobs);
  return r;
}

export function aggregate(current, filters={}, baseline=null, remote=false) {
  const steps = new Map(), tools = new Map(), profiles = new Map();
  const people = new Map(), routines = new Map(), lanes = new Map();
  for (const [id,s] of current.items) {
    const {metric,labels:l} = s;
    if ((filters.persona && filters.persona!==l.persona) || (filters.routine && filters.routine!==l.routine)) continue;
    const v = baseline ? Math.max(0,s.value-(baseline.items.get(id)?.value||0)) : s.value;
    // Keep zero-valued histogram boundaries for interpolation.
    if (!v && !metric.endsWith('_bucket')) continue;
    addWork(row(people,l.persona,l.persona,''),metric,l,v);
    addWork(row(routines,l.routine,l.routine,''),metric,l,v);
    if (!l.step) continue;
    const step = row(steps,key(l.persona,l.routine,l.primitive,l.step),l.step,`${l.primitive} · ${l.persona} · ${l.routine}`);
    step.group = l.primitive;
    addWork(step,metric,l,v);
    if (l.lane && (!filters.lane || filters.lane === l.lane)) {
      const lane = row(lanes,l.lane,l.lane,'');
      add(lane,metric,l,v);
      add(row(lane.related,key(l.model,l.pass),l.pass,l.model),metric,l,v);
    }
    if (l.profile && (!filters.profile || filters.profile === l.profile)) {
      const profile = row(profiles,l.profile,l.profile,'');
      add(profile,metric,l,v);
      if (!l.tool) continue;
      const tool = row(tools,key(l.profile,l.server,l.tool),l.tool,`${l.server} · ${l.profile}`);
      add(tool,metric,l,v);
      add(row(step.related,tool.id,tool.title,tool.subtitle),metric,l,v);
      add(row(tool.related,step.id,step.title,step.subtitle),metric,l,v);
    }
  }
  const measured = map => [...map.values()].filter(r => r.count || r.exits || r.calls || r.responses || r.input || r.output ||
    r.tools || r.proposals || r.rejected || r.sleep || r.execution || r.jobs || r.errors || r.budget || r.other || r.deferred);
  const result = {};
  for (const [name,map] of Object.entries({steps,tools,profiles,people,routines,lanes})) {
    result[name] = measured(map).map(r => finish(r,remote));
  }
  for (const r of result.lanes) r.passes = measured(r.related).map(p => finish(p,remote));
  return result;
}
