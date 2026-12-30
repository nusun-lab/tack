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
    case 'tools':
      return toolInventory(arr(view.toolProfiles), params);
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

function toolInventory(profiles, params) {
  // Include the selected profile in the reverse links even when its details are above the tables.
  const servers = new Map();
  for (const profile of profiles) {
    for (const [id, policy] of Object.entries(obj(profile.servers))) {
      if (!policy.connection) continue;
      if (!servers.has(id)) servers.set(id, {id, connection:policy.connection, profiles:[]});
      servers.get(id).profiles.push(profile.id);
    }
  }
  const others = profiles.filter(p => p.id !== params.get('profile'));
  const scope = {persona:params.get('persona'), routine:params.get('routine')};
  return `<section class="tool-inventory">
    <div class="pf-head"><h2>Inventory</h2></div>
    <div class="inventory-columns">
      <div>
        <div class="pf-head"><h3>MCP servers (${servers.size})</h3></div>
        <div class="stack">${[...servers.values()].map(s => serverInfo(s, scope)).join('') ||
          '<div class="empty">No MCP servers configured.</div>'}</div>
      </div>
      <div>
        <div class="pf-head"><h3>${others.length < profiles.length ? 'Other tool profiles' : 'Tool profiles'} (${others.length})</h3></div>
        ${others.map(profileInfo).join('') || `<div class="empty">${profiles.length ? 'Selected profile shown above.' : 'No tool profiles configured.'}</div>`}
      </div>
    </div>
  </section>`;
}

function serverInfo({id, connection: server, profiles}, scope) {
  // Display the endpoint without URL credentials, query parameters or fragments.
  const url = URL.canParse(server.url) ? new URL(server.url) : null;
  return `<article class="card">
    <div class="inventory-title"><h3>${esc(id)}</h3><span class="label mono">${esc(server.transportType || '')}</span></div>
    <div class="mono">${url?.host ? esc(url.origin + url.pathname) : '(not configured)'}</div>
    <dl class="kv">
      <dt>Auth header</dt><dd class="mono">${esc(server.authHeaderName || 'none')}</dd>
      <dt>Extra headers</dt><dd>${arr(server.extraHeaderNames).map(key => `<span class="label mono">${esc(key)}</span>`).join(' ') || 'none'}</dd>
    </dl>
    <h4>Tool profiles</h4>
    <div class="row">${profiles.map(profile => entityLink('tools',{...scope,profile},profile)).join('')}</div>
  </article>`;
}

export function profileInfo(p) {
  const servers = Object.entries(obj(p.servers));
  const mcpServerIds = servers.filter(([, policy]) => policy.connection).map(([id]) => id);
  return `<details class="tool-profile" ${detailAttrs(`tool-profile:${p.id}`)}>
    <summary><span class="profile-heading">${esc(p.id)}
      <span class="row">${mcpServerIds.map(s => `<span class="label mono">${esc(s)}</span>`).join('') ||
        '<span class="muted">No MCP servers</span>'}</span>
    </span></summary>
    <h4>Prompt guidance</h4>
    ${p.promptGuidance ? `<pre>${esc(p.promptGuidance)}</pre>` : '<p class="muted">None.</p>'}
    <div class="policy-list">${servers.map(([id, policy]) => renderToolPolicy(id, policy)).join('') ||
      '<div class="empty">No policies declared.</div>'}</div>
  </details>`;
}

function renderToolPolicy(server, policy) {
  const allowed = arr(policy.allowedTools);
  const denied = arr(policy.deniedTools);
  const explicit = !policy.allowAll && allowed.length > 0;
  const mode = explicit ? `explicit allow list (${allowed.length})` : `broad access (${denied.length} denied)`;
  return `<div class="step-panel">
    <div class="row"><strong class="mono">${esc(server)}</strong><span class="policy-mode ${explicit ? 'allow' : 'deny'}">${esc(mode)}</span></div>
    <h4>Allowed tools</h4>
    ${explicit ? renderToolChips(allowed) : '<p class="muted">All discovered tools except denied tools.</p>'}
    <h4>Denied tools (${denied.length})</h4>
    ${renderToolChips(denied) || '<p class="muted">None.</p>'}
  </div>`;
}

function renderToolChips(tools) {
  return arr(tools).length ? `<div class="tool-list">${arr(tools).map(tool => `<span class="tool-chip">${esc(tool)}</span>`).join('')}</div>` : '';
}
