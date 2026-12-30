// Run with node src/test/smoke/workspace-metrics.test.mjs (Node 22.7+).
import assert from 'node:assert/strict';
import test from 'node:test';
import {aggregate, snapshot} from '../../main/resources/META-INF/resources/workspace/assets/profile-data.js';

const owner = {persona:'p',routine:'r'};
const step = {...owner,primitive:'act',step:'work'};
const metric = (name,labels,value) => ({metric:'tack_'+name,labels,value});
const data = (...samples) => snapshot({samples,periods:[]});

test('persona and routine rollups preserve reused step IDs and independent failure signals',()=>{
  const current=data(
    metric('step_duration_seconds_count',step,2),
    metric('step_duration_seconds_count',{...step,persona:'q'},3),
    metric('step_duration_seconds_count',{...step,routine:'s'},4),
    metric('step_exits_total',{...step,reason:'budget'},1),
    metric('step_exits_total',{...step,reason:'other'},1),
    metric('step_failures_total',step,1),
    metric('step_results_total', {...step,result:'FAILED'},1),
    metric('step_interruptions_total',{...step,reason:'budget'},1));
  const {people,routines,steps}=aggregate(current);
  assert.deepEqual(people.map(p=>p.count),[6,3]);
  assert.deepEqual(routines.map(r=>r.count),[5,4]);
  assert.equal(steps.length,3);
  assert.equal(steps[0].results.get('FAILED'),1);
  assert.equal(steps[0].failure,0.5);
  assert.equal(steps[0].exhaustion,0.5);
  assert.equal(aggregate(current,owner).steps.length,1);
});

test('executor timers, profile rejections and nested step time stay separate',()=>{
  const tool={...step,server:'s',profile:'a',tool:'lookup'};
  const current=data(
    metric('step_duration_seconds_count',step,1),
    metric('step_duration_seconds_sum',step,30),
    metric('tool_duration_seconds_sum',tool,2),
    metric('tool_duration_seconds_count',tool,3),
    metric('tool_failures_total',{...tool,reason:'timeout'},1),
    metric('tool_duration_seconds_count',{...tool,profile:'b'},2),
    metric('tool_duration_seconds_count',{...tool,server:'t'},1),
    metric('tool_rejections_total',{...step,profile:'a',reason:'arguments'},4));
  const {steps,tools,profiles,people,routines}=aggregate(current);
  for (const [work] of [people,routines,steps]) {
    assert.equal(work.count,1);
    assert.equal(work.seconds,30);
    assert.equal(work.tools,6);
    assert.equal(work.toolErrors,1);
    assert.equal(work.errors,0);
  }
  assert.equal(tools.length,3);
  assert.equal(steps[0].related.size,3);
  assert.equal(tools[0].related.get(steps[0].id).count,3);
  assert.deepEqual(profiles.map(p=>p.count),[4,2]);
  assert.equal(profiles[0].failure,0.25);
  assert.equal(profiles[0].rejected,4);
  const selected=aggregate(current,{profile:'b'});
  assert.deepEqual(selected.profiles.map(p=>[p.id,p.count,p.rejected]),[['b',2,0]]);
  assert.deepEqual(selected.tools.map(t=>[t.title,t.count]),[['lookup',2]]);
  const unmeasured=aggregate(current,{profile:'unused'});
  assert.deepEqual(unmeasured.profiles,[]);
  assert.deepEqual(unmeasured.tools,[]);
});

test('lane metrics retain model and pass boundaries, including open steps',()=>{
  const call={...step,model:'m',pass:'ACTION',lane:'a'};
  const current=data(
    metric('inference_queue_seconds_count',call,2),
    metric('inference_queue_seconds_sum',call,0.6),
    metric('model_calls_total',call,7),
    metric('model_responses_total',{...call,finish:'STOP'},6),
    metric('model_tokens_total',{...call,direction:'input'},70),
    metric('model_tokens_total',{...call,model:'n',direction:'input'},20),
    metric('model_tokens_total',{...call,pass:'DECISION',direction:'input'},10),
    metric('model_tokens_total',{...call,lane:'b',direction:'output'},3));
  const {steps,lanes}=aggregate(current);
  assert.equal(steps[0].count,0);
  assert.equal(steps[0].tokens,103);
  assert.equal(lanes[0].claimTime,0.3);
  assert.equal(lanes[0].calls,7);
  assert.equal(lanes[0].responses,6);
  assert.deepEqual(lanes[0].passes.map(p=>p.input),[70,20,10]);
  assert.equal(aggregate(current,{lane:'b'}).lanes[0].output,3);
});

test('opening a window during sleep counts only the remaining delay once',()=>{
  const sleep={...owner,phase:'sleep'};
  const baseline=snapshot({samples:[],periods:[{...sleep,live:true,start:1000,end:4000}]});
  const current=snapshot({
    samples:[metric('persona_time_seconds_sum',sleep,5)],
    periods:[{...sleep,live:false,start:1000,end:6000},{...owner,phase:'execution',live:true,start:6000,end:8000}]
  });
  const [person]=aggregate(current,{},baseline).people;
  assert.equal(person.sleep,2);
  assert.equal(person.execution,2);
  assert.equal(person.sleepShare,0.5);
  assert.equal(aggregate(current,{},current).people.length,0);
});

test('live interruptions and exits can fall in different windows',()=>{
  const sample = (count,budget,other) => data(
    metric('step_duration_seconds_count',step,count),
    metric('step_interruptions_total',{...step,reason:'budget'},2),
    metric('step_exits_total',{...step,reason:'budget'},budget),
    metric('step_exits_total',{...step,reason:'other'},other));
  const open = sample(1,0,1);
  for (const group of ['people','routines','steps']) {
    const current = aggregate(open)[group][0];
    assert.equal(current.budget,2);
    assert.equal(current.exhaustion,0);
    const next = aggregate(sample(4,2,2),{},open)[group][0];
    assert.equal(next.budget,0);
    assert.equal(next.exhaustion,2/3);
  }
  const historical = data(metric('step_duration_seconds_count',step,1),
    metric('step_interruptions_total',{...step,reason:'budget'},2));
  assert.equal(aggregate(historical,{},null,true).steps[0].exhaustion,null);
});
