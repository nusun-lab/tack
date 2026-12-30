const DETAILS_STORAGE_KEY = 'agent-workspace:open-details';
const esc = value => String(value ?? '').replace(/[&<>'"]/g, ch => ({'&':'&amp;','<':'&lt;','>':'&gt;',"'":'&#39;','"':'&quot;'}[ch]));
const arr = value => Array.isArray(value) ? value : [];
const obj = value => value && typeof value === 'object' ? value : {};
const openDetailKeys = loadOpenDetailKeys();
function loadOpenDetailKeys() {
  try { return new Set(JSON.parse(localStorage.getItem(DETAILS_STORAGE_KEY) || '[]')); }
  catch { return new Set(); }
}

function saveOpenDetailKeys() {
  try { localStorage.setItem(DETAILS_STORAGE_KEY, JSON.stringify([...openDetailKeys])); }
  catch {}
}

function detailAttrs(key) {
  return `data-detail-key="${esc(key)}"${openDetailKeys.has(key) ? ' open' : ''}`;
}

document.addEventListener('toggle', event => {
  const el = event.target;
  if (!el || !el.isConnected || el.tagName !== 'DETAILS') return;
  const key = el.dataset.detailKey;
  if (!key) return;
  if (el.open) openDetailKeys.add(key);
  else openDetailKeys.delete(key);
  saveOpenDetailKeys();
}, true);
function ansiToCss(color) {
  const match = String(color || '').match(/38;2;(\d+);(\d+);(\d+)/);
  return match ? `rgb(${match[1]} ${match[2]} ${match[3]})` : '#F58920';
}

function toggleAllDetails(open) {
  document.querySelectorAll('details[data-global-detail][data-detail-key]').forEach(el => {
    el.open = open;
    if (open) openDetailKeys.add(el.dataset.detailKey);
    else openDetailKeys.delete(el.dataset.detailKey);
  });
  saveOpenDetailKeys();
}

export { arr, obj, esc, detailAttrs, ansiToCss, toggleAllDetails };

const pages = {mission:'Mission', personas:'Personas', routines:'Routines', 'inference-lanes':'Inference Lanes', tools:'Tools'};

export function pageUrl(page, params = {}) {
  const path = page === 'mission' ? '/workspace.html' : '/workspace/' + page + '.html';
  const query = new URLSearchParams(Object.entries(params).filter(([,v]) => v)).toString();
  return path + (query ? '?' + query : '');
}

export function entityLink(page, params, label) {
  return `<a href="${esc(pageUrl(page,params))}">${esc(label)}</a>`;
}

export function navigation() {
  const page = Object.keys(pages).find(id => pageUrl(id) === location.pathname) || 'mission';
  document.title = pages[page] + ' · Tack Workspace';
  document.querySelector('header').innerHTML = `<div class="topbar">
    <a class="brand" href="/workspace.html">
      <img class="brand-logo" src="/camel-tack-logo.png" alt="">
      <div class="brand-copy">
        <p class="brand-title">Camel Tack</p>
        <p class="brand-tagline">the stuff you need to ride</p>
      </div>
    </a>
    <nav aria-label="Workspace">${Object.entries(pages).map(([id,name]) =>
      `<a href="${pageUrl(id)}" ${page===id?'aria-current="page"':''}>${name}</a>`).join('')}</nav>
  </div>`;
  return page;
}

export async function readWorkspace() {
  const response = await fetch('/workspace/view', {cache:'no-store'});
  if (!response.ok) throw new Error(`Workspace request failed (${response.status})`);
  return response.json();
}
