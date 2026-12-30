import { arr, obj, esc, detailAttrs, ansiToCss, entityLink } from './workspace.js';

// A selected definition already has a card alongside its measurements.
function inventoryGroup(label, entries, render, selected) {
  const rest = entries.filter(entry => entry.id !== selected);
  const other = rest.length !== entries.length;
  if (other && !rest.length) return '';
  const cards = rest.map(entry => render(entry)).join('');
  return `<section>
    <div class="pf-head"><h2>Inventory · ${other ? 'Other ' : ''}${label} (${rest.length})</h2></div>
    <div class="grid">${cards || `<div class="empty">No ${label} configured.</div>`}</div>
  </section>`;
}

export function pageInventory(page, view, params) {
  switch (page) {
    case 'personas':
      return inventoryGroup('personas', arr(view.personas), personaInfo, params.get('persona'));
    case 'routines':
      return inventoryGroup('routines', arr(view.routines), routineInfo, params.get('routine'));
    case 'inference-lanes':
      return inventoryGroup('inference lanes', arr(view.inferenceLanes), laneInfo);
    case 'tools': {
      const profiles = arr(view.toolProfiles);
      const servers = [...mcpServers(profiles)].map(([id, connection]) => ({id, connection}));
      const selected = ['profiles', 'servers'].includes(params.get('show')) ? null : params.get('profile');
      return inventoryGroup('MCP servers', servers, serverInfo) +
        inventoryGroup('tool profiles', profiles, profileInfo, selected);
    }
  }
}

export function personaInfo(p) {
  return `<article class="card">
    <div class="inventory-title"><h3><span class="persona-dot" style="background:${ansiToCss(p.color)}"></span> ${esc(p.name)}</h3><code>${esc(p.id)}</code></div>
    <div class="row"><span class="label">${esc(p.label)}</span><span class="label">${p.agentRunStartAssignable ? 'Assignable by agents' : 'Mission submission only'}</span></div>
    <p>${esc(p.description)}</p>
    <details data-global-detail ${detailAttrs(`persona:${p.id}:traits`)}><summary>Traits (${arr(p.traits).length})</summary><ul>${arr(p.traits).map(x => `<li>${esc(x)}</li>`).join('')}</ul></details>
    <details data-global-detail ${detailAttrs(`persona:${p.id}:identities`)}><summary>External identities (${Object.keys(obj(p.identities)).length})</summary>${renderSafeIdentities(obj(p.identities))}</details>
  </article>`;
}

function renderSafeIdentities(identities) {
  const rows = Object.entries(identities).map(([key, identity]) => {
    const safe = obj(identity);
    return `<div class="identity-row"><span class="mono">${esc(safe.platform || key)}</span><span>${esc(safe.handle || '(no handle)')}</span></div>`;
  });
  return rows.length ? `<div class="identity-list">${rows.join('')}</div>` : '<div class="empty">No external identities.</div>';
}

export function routineInfo(r,persona) {
  const laneLink = lane => entityLink('inference-lanes',{persona,routine:r.id,lane},lane);
  return `<article class="card">
    <div class="inventory-title"><h3>${esc(r.name)}</h3><code>${esc(r.id)}</code></div>
    <p>${esc(r.description)}</p>
    <dl class="kv">
      <dt>Route URI</dt><dd class="mono">${esc(r.routeUri)}</dd>
      <dt>Default lane</dt><dd>${laneLink(r.defaultLane)}</dd>
      ${Object.entries(obj(r.laneBindings)).map(([pass,lane])=>
        `<dt>${esc(pass)}</dt><dd>${laneLink(lane)}</dd>`).join('')}
    </dl>
    ${arr(r.subroutines).length ? `<details data-global-detail ${detailAttrs(`routine:${r.id}:subroutines`)}><summary>Subroutines (${arr(r.subroutines).length})</summary><div class="stack">${arr(r.subroutines).map(s => `<div class="step-panel"><strong>${esc(s.id)}</strong><p>${esc(s.description)}</p><code>${esc(s.routeUri)}</code></div>`).join('')}</div></details>` : ''}
  </article>`;
}

function laneInfo(l) {
  return `<article class="card">
    <div class="inventory-title"><h3>${esc(l.id)}</h3><span class="pill">Parallelism · ${esc(l.parallelism)}</span></div>
    <dl class="kv"><dt>Model</dt><dd>${esc(l.model || "(global fallback)")}</dd><dt>Partition key</dt><dd>${esc(l.partitionKeyStrategy)}</dd><dt>Request topic</dt><dd class="mono">${esc(l.requestTopic)}</dd><dt>Reply topic</dt><dd class="mono">${esc(l.responseTopic)}</dd><dt>Endpoint</dt><dd>${esc(l.endpoint || '(global fallback)')}</dd><dt>API key config</dt><dd class="mono">${esc(l.apiKeyConfigKey)}</dd><dt>API key env</dt><dd class="mono">${esc(l.apiKeyEnvVariable)}</dd></dl>
  </article>`;
}

function mcpServers(profiles) {
  const servers = new Map();
  for (const profile of profiles) {
    for (const [id, policy] of Object.entries(obj(profile.servers))) {
      if (policy.connection) servers.set(id, policy.connection);
    }
  }
  return servers;
}

function serverInfo({id, connection: server}) {
  return `<article class="card">
    <div class="inventory-title"><h3>${esc(id)}</h3><span class="label mono">${esc(server.transportType || '')}</span></div>
    <dl class="kv"><dt>URL</dt><dd>${esc(server.url || '(not configured)')}</dd><dt>Auth header</dt><dd class="mono">${esc(server.authHeaderName || '')}</dd><dt>Extra headers</dt><dd>${arr(server.extraHeaderNames).map(key => `<span class="label mono">${esc(key)}</span>`).join(' ') || '<span class="muted">none</span>'}</dd></dl>
  </article>`;
}

export function profileInfo(p) {
  const servers = Object.entries(obj(p.servers));
  const mcpServerIds = servers.filter(([, policy]) => policy.connection).map(([id]) => id);
  return `<article class="card">
    <div class="inventory-title"><h3>${esc(p.id)}</h3></div>
    <dl class="kv">
      <dt>MCP servers</dt><dd>${mcpServerIds.map(s => `<span class="label mono">${esc(s)}</span>`).join(' ') || '<span class="muted">none</span>'}</dd>
    </dl>
    <details data-global-detail ${detailAttrs(`tool-profile:${p.id}:guidance`)}><summary>Prompt guidance</summary><pre>${esc(p.promptGuidance || '')}</pre></details>
    <h4>Policy</h4>
    <div class="policy-list">${servers.map(([id, policy]) => renderToolPolicy(p.id, id, policy)).join('') || '<div class="empty">No servers declared.</div>'}</div>
  </article>`;
}

function renderToolPolicy(profileId, server, policy) {
  const allowed = arr(policy.allowedTools);
  const denied = arr(policy.deniedTools);
  const explicit = !policy.allowAll && allowed.length > 0;
  const mode = explicit ? `explicit allow list (${allowed.length})` : `broad access (${denied.length} denied)`;
  return `<details class="policy-server" data-global-detail ${detailAttrs(`tool-profile:${profileId}:policy:${server}`)}>
    <summary><span class="policy-summary"><span class="policy-summary-name"><strong class="mono">${esc(server)}</strong></span><span class="policy-mode ${explicit ? 'allow' : 'deny'}">${esc(mode)}</span></span></summary>
    <h4>Allowed tools</h4>
    ${explicit ? renderToolChips(allowed) : '<p class="muted">All discovered tools except denied tools.</p>'}
    <h4>Denied tools (${denied.length})</h4>
    ${renderToolChips(denied) || '<p class="muted">None.</p>'}
  </details>`;
}

function renderToolChips(tools) {
  return arr(tools).length ? `<div class="tool-list">${arr(tools).map(tool => `<span class="tool-chip">${esc(tool)}</span>`).join('')}</div>` : '';
}
