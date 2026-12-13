import { GOOGLE_CLIENT_ID } from './config.js';
import {
  regions, windows, regionLabel, windowLabel, regionForLanguage, feedUrl, feedPage, feedFromLink, cleanFeed, titledFeed, touch,
  mergeConfigs, proxyUrlValid, proxyKey as newKey,
} from './core/rssignal.mjs';
import { loadConfig, saveConfig, loadItems, saveItems, clearItems, meta, setMeta } from './lib/store.js';
import { fetchFeeds, callProxy, PROXY_VERSION, PROXY_BAD_KEY } from './lib/fetch.js';

const STALE = 10 * 60 * 1000;
const PULL_EVERY = 2 * 60 * 1000;
const REGIONS = regions();
const WINDOWS = windows();
const SAMPLE_FEED = { type: 'topic', query: 'weather', region: 'en-US', when: '1d' };
const $ = (id) => document.getElementById(id);
const el = (tag, props = {}, ...children) => {
  const e = Object.assign(document.createElement(tag), props);
  e.append(...children.filter((c) => c != null && c !== false));
  return e;
};
const icon = (name) => {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('class', 'icon');
  const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  use.setAttribute('href', `#i-${name}`);
  svg.append(use);
  return svg;
};

let config = loadConfig();
let refreshing = false;
let syncing = false;
let syncTimer;
let syncAgain = false;
let editingId = null;
// Created once and moved into each feed header, so a render mid-refresh doesn't cut the spin animation.
const refreshButton = el('button', { type: 'button', id: 'refresh', className: 'icon-btn', title: 'Refresh', ariaLabel: 'Refresh', onclick: () => refresh(true) }, icon('refresh'));

// ---------- Rendering ----------

function selected() {
  const id = meta().selected;
  return config.feeds.find((f) => f.id === id) || config.feeds[0] || null;
}

function render() {
  renderFeeds();
  renderMain();
  renderBanner();
  renderDriveButton();
}

function renderFeeds() {
  const current = selected();
  const nav = $('feeds');
  const hasFeeds = config.feeds.length > 0;
  nav.hidden = !hasFeeds;
  if (!hasFeeds) { nav.replaceChildren(); return; }
  const buttons = config.feeds.map((f) => {
    const entry = loadItems(f.id);
    const failed = entry && (entry.error || entry.needsProxy);
    const badge = failed
      ? el('span', { className: 'feed-warn', title: 'Could not load' }, icon('warn'))
      : entry?.items?.length ? el('span', { className: 'feed-count', textContent: String(entry.items.length) }) : null;
    const b = el('button', { type: 'button', className: 'feed' + (f === current ? ' active' : ''), title: f.name },
      el('span', { className: 'feed-name', textContent: f.name }),
      badge);
    b.setAttribute('aria-current', f === current ? 'true' : 'false');
    b.onclick = () => { setMeta({ selected: f.id }); render(); };
    return b;
  });
  const label = el('span', { className: 'feeds-label', textContent: 'Feeds' });
  const add = el('button', { type: 'button', className: 'feed add', onclick: () => openFeedDialog(null) }, icon('plus'), el('span', { textContent: 'Add feed' }));
  nav.replaceChildren(label, ...buttons, add);
  nav.querySelector('.active')?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
}

function renderMain() {
  const main = $('main');
  const feed = selected();
  if (!feed) {
    main.replaceChildren(welcome());
    return;
  }
  const entry = loadItems(feed.id);
  const source = feed.type === 'topic'
    ? `Google News · ${regionLabel(feed.region).split(' · ')[1]} · ${windowLabel(feed.when)}`
    : new URL(feed.url).hostname.replace(/^www\./, '');
  const head = el('div', { className: 'feed-head' },
    el('div', {},
      el('h2', { textContent: feed.name }),
      el('p', { className: 'feed-meta' }, source, entry?.fetched ? ` · updated ${ago(entry.fetched)}` : '',
        ...(config.proxy ? [' · ', el('button', { type: 'button', className: 'link', textContent: 'via proxy', title: 'Proxy settings', onclick: openProxy })] : []))),
    el('div', { className: 'head-actions' },
      refreshButton,
      el('a', { className: 'icon-btn', href: feedPage(feed), target: '_blank', rel: 'noopener', title: 'Open website', ariaLabel: 'Open website' }, icon('external')),
      el('button', { type: 'button', className: 'icon-btn', title: 'Edit feed', ariaLabel: 'Edit feed', onclick: () => openFeedDialog(feed) }, icon('edit'))));

  const parts = [head];
  if (entry?.needsProxy) {
    parts.push(el('div', { className: 'notice' },
      el('p', {}, el('strong', { textContent: 'Blocked by CORS. ' }),
        feed.type === 'topic' ? 'Google News' : 'This site',
        ' doesn’t allow direct requests. Set up your own Google Apps Script proxy to load it.'),
      el('button', { type: 'button', className: 'btn primary', textContent: 'Set up proxy', onclick: openProxy })));
  } else if (entry?.error) {
    const check = config.proxy ? [' ', el('button', { type: 'button', className: 'link', textContent: 'Check proxy', onclick: openProxy })] : [];
    parts.push(el('div', { className: 'notice error' }, el('p', {}, entry.error, ...check)));
  }
  const items = entry?.items || [];
  if (items.length) {
    const list = el('ol', { className: 'items' });
    const frag = document.createDocumentFragment();
    for (const it of items) {
      const info = [it.s, it.d ? ago(it.d) : ''].filter(Boolean).join(' · ');
      frag.append(el('li', {},
        el('a', { href: it.l, target: '_blank', rel: 'noopener noreferrer' },
          el('span', { className: 'title', textContent: it.t }),
          info ? el('span', { className: 'meta', textContent: info }) : null)));
    }
    list.append(frag);
    parts.push(list);
  } else if (!entry) {
    parts.push(el('p', { className: 'muted center', textContent: refreshing ? 'Loading…' : 'Not loaded yet.' }));
  } else if (!entry.error && !entry.needsProxy) {
    parts.push(el('p', { className: 'muted center', textContent: 'No headlines right now. Try choosing a longer time range.' }));
  }
  main.replaceChildren(...parts);
}

function welcome() {
  const region = regionForLanguage(navigator.language || 'en-US');
  const ideas = ['World news', 'Technology', 'Climate change', 'Football', 'Science'];
  return el('div', { className: 'welcome' },
    el('h2', { textContent: 'Follow any news topic' }),
    el('p', { className: 'muted', textContent: 'Pick a topic below, or add your own news link. Connect Google Drive to keep the same list on all your devices.' }),
    el('div', { className: 'chips' }, ...ideas.map((q) => el('button', {
      type: 'button', className: 'chip', textContent: q,
      onclick: () => addFeed({ type: 'topic', query: q, name: q, region, when: '1d' }),
    }))),
    el('button', { type: 'button', className: 'btn primary', onclick: () => openFeedDialog(null) }, icon('plus'), 'Add feed'));
}

function renderBanner() {
  const b = $('banner');
  const m = meta();
  if (config.proxy && m.proxyVersion && m.proxyVersion < PROXY_VERSION) {
    b.replaceChildren(el('span', { textContent: 'Your proxy has an update. ' }),
      el('button', { type: 'button', className: 'link', textContent: 'Update it', onclick: openProxy }));
    b.hidden = false;
  } else {
    b.hidden = true;
  }
}

function renderDriveButton() {
  const b = $('drive');
  const m = meta();
  b.hidden = !GOOGLE_CLIENT_ID;
  const on = m.driveConnected && hasDriveToken();
  b.className = 'btn sync' + (syncing ? ' busy' : on ? ' on' : m.driveConnected ? ' off' : '');
  $('drive-label').textContent = syncing ? 'Syncing…' : on ? 'Synced' : m.driveConnected ? 'Sign in' : 'Sync';
  b.title = on && m.lastSync ? `Synced with Google Drive ${ago(m.lastSync)}` : 'Google Drive sync';
}

const rtf = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto', style: 'short' });
function ago(t) {
  const s = Math.round((t - Date.now()) / 1000);
  const a = Math.abs(s);
  if (a < 60) return rtf.format(0, 'second');
  if (a < 3600) return rtf.format(Math.round(s / 60), 'minute');
  if (a < 86400) return rtf.format(Math.round(s / 3600), 'hour');
  if (a < 30 * 86400) return rtf.format(Math.round(s / 86400), 'day');
  return new Date(t).toLocaleDateString();
}

// ---------- Loading ----------

async function refresh(force = false) {
  if (refreshing || !config.feeds.length) return;
  const stale = force || config.feeds.some((f) => {
    const e = loadItems(f.id);
    return !e || Date.now() - e.fetched > STALE;
  });
  if (!stale) return;
  refreshing = true;
  spin(true);
  try {
    const { results, proxyVersion } = await fetchFeeds(config.feeds, config);
    for (const [id, r] of results) {
      const prev = loadItems(id);
      // On a failed refresh keep showing the last good headlines, with the error.
      const items = r.items.length || !prev ? r.items : prev.items;
      saveItems(id, { ...r, items, fetched: r.error || r.needsProxy ? prev?.fetched || 0 : Date.now() });
    }
    if (proxyVersion) setMeta({ proxyVersion });
    const feeds = config.feeds.map((f) => titledFeed(f, results.get(f.id)?.title || '') || f);
    if (feeds.some((f, i) => f.name !== config.feeds[i].name)) {
      config = { ...config, feeds };
      commit();
    }
  } finally {
    refreshing = false;
    spin(false);
    render();
  }
}

const SPIN = 800;
let spinner;
/** Loops the refresh icon (anticlockwise, like its arrows) while loading. Stopping finishes the current turn, so even a quick refresh shows a full loop. */
function spin(on) {
  const button = refreshButton;
  if (on) {
    if (!spinner) {
      const a = button.querySelector('.icon').animate({ transform: ['rotate(0)', 'rotate(-360deg)'] }, { duration: SPIN, iterations: Infinity });
      a.onfinish = () => {
        if (spinner !== a) return;
        spinner = null;
        button.classList.remove('spinning');
      };
      spinner = a;
      button.classList.add('spinning');
    }
    spinner.effect.updateTiming({ iterations: Infinity });
  } else if (spinner) {
    spinner.effect.updateTiming({ iterations: Math.max(1, Math.ceil(spinner.currentTime / SPIN)) });
  }
}

// ---------- Editing ----------

function commit() {
  config = touch(config);
  saveConfig(config);
  clearItems(config.feeds.map((f) => f.id));
  render();
  scheduleSync();
}

function addFeed(fields) {
  const feed = cleanFeed(fields);
  if (!feed) return;
  config.feeds.push(feed);
  setMeta({ selected: feed.id });
  commit();
  refresh(true);
}

function fillSelect(select, options) {
  select.replaceChildren(...options.map((o) => el('option', { value: o.id, textContent: o.label })));
}

function formFeed() {
  const raw = $('f-input').value.trim();
  const name = $('f-name').value;
  const link = feedFromLink(raw);
  if (link?.type === 'url') return { type: 'url', url: link.url, name };
  if (/^https?:\/\//i.test(raw)) return { type: 'url', url: raw, name };
  return { type: 'topic', query: link?.type === 'topic' ? link.query : raw, region: $('f-region').value, when: $('f-when').value, name };
}

function updateFeedForm() {
  const raw = $('f-input').value.trim();
  const isUrl = /^https?:\/\//i.test(raw);
  $('f-topic-opts').hidden = isUrl;
  $('f-hint').replaceChildren(...(isUrl
    ? ['RSS or Atom feed URL.']
    : ['Google News topic, or any RSS/Atom URL. Use quotes, ', el('code', { textContent: 'OR' }), ', or ', el('code', { textContent: '-word' }), ' to filter.']));
  const f = cleanFeed(formFeed());
  $('f-name').placeholder = f ? f.name : '';
  $('f-preview').hidden = true;
  $('f-error').hidden = true;
}

function updateMoveButtons() {
  const i = config.feeds.findIndex((f) => f.id === editingId);
  $('f-up').hidden = $('f-down').hidden = config.feeds.length < 2;
  $('f-up').disabled = i <= 0;
  $('f-down').disabled = i < 0 || i >= config.feeds.length - 1;
}

function openFeedDialog(feed) {
  editingId = feed?.id || null;
  $('feed-dialog-title').textContent = feed ? 'Edit feed' : 'Add feed';
  $('f-edit-actions').hidden = !feed;
  $('f-input').value = feed ? (feed.type === 'topic' ? feed.query : feed.url) : '';
  $('f-region').value = feed?.region || regionForLanguage(navigator.language || '');
  $('f-when').value = feed?.type === 'topic' ? feed.when : '1d';
  $('f-name').value = feed && feed.name !== cleanFeed({ ...feed, name: '' })?.name ? feed.name : '';
  updateFeedForm();
  if (feed) updateMoveButtons();
  $('feed-dialog').showModal();
  (feed ? $('f-name') : $('f-input')).focus();
}

function moveFeed(delta) {
  const i = config.feeds.findIndex((f) => f.id === editingId);
  const j = i + delta;
  if (i < 0 || j < 0 || j >= config.feeds.length) return;
  [config.feeds[i], config.feeds[j]] = [config.feeds[j], config.feeds[i]];
  commit();
  updateMoveButtons();
}

/** Explains why the form has no valid feed yet. */
function showFormError(fields) {
  $('f-error').hidden = false;
  $('f-error').textContent = fields.type === 'topic' ? 'Enter a topic or link.' : 'Enter a valid web link starting with http:// or https://.';
  $('f-input').focus();
}

async function preview() {
  const fields = formFeed();
  const feed = cleanFeed(fields);
  const box = $('f-preview');
  if (!feed) return showFormError(fields);
  box.hidden = false;
  box.replaceChildren(el('p', { className: 'muted', textContent: 'Loading…' }));
  const { results } = await fetchFeeds([feed], { ...config, settings: { ...config.settings, maxItems: 5 } });
  const r = results.get(feed.id);
  if (r.needsProxy) box.replaceChildren(el('p', { className: 'muted', textContent: 'Can’t preview this without a proxy, but you can still save it.' }));
  else if (r.error) box.replaceChildren(el('p', { className: 'error', textContent: r.error }));
  else if (!r.items.length) box.replaceChildren(el('p', { className: 'muted', textContent: 'No headlines found.' }));
  else box.replaceChildren(el('ul', {}, ...r.items.map((it) => el('li', { textContent: it.t }))));
}

// ---------- Google Drive ----------

let drive;
const loadDrive = () => (drive ??= import('./lib/drive.js'));
const hasDriveToken = () => {
  try { const t = JSON.parse(sessionStorage.getItem('rssignal:drive-token')); return !!t && t.expires > Date.now() + 60000; } catch { return false; }
};

async function sync(interactive = false) {
  if (!GOOGLE_CLIENT_ID) return;
  if (syncing) { syncAgain = true; return; }
  const d = await loadDrive();
  syncing = true;
  renderDriveButton();
  renderDrive();
  try {
    if (!d.hasToken()) {
      if (!interactive) return;
      await d.connect(GOOGLE_CLIENT_ID, !meta().driveConnected);
    }
    const remote = await d.readRemote();
    const before = JSON.stringify(config.feeds);
    const { config: next, push } = mergeConfigs(config, remote, !meta().lastSync);
    if (push) await d.writeRemote(next);
    config = next;
    saveConfig(config);
    setMeta({ driveConnected: true, lastSync: Date.now(), driveError: null });
    if (JSON.stringify(config.feeds) !== before) {
      clearItems(config.feeds.map((f) => f.id));
      refresh(true);
    }
  } catch (e) {
    setMeta({ driveError: e.message });
  } finally {
    syncing = false;
    render();
    renderDrive();
    if (syncAgain) { syncAgain = false; sync(); }
  }
}

function scheduleSync() {
  if (!GOOGLE_CLIENT_ID || !meta().driveConnected || !hasDriveToken()) return;
  clearTimeout(syncTimer);
  syncTimer = setTimeout(() => sync(), 1500);
}

function renderDrive() {
  const m = meta();
  const state = $('drive-state');
  const connected = !!m.driveConnected;
  $('drive-connect').hidden = connected;
  $('drive-sync').hidden = !connected;
  $('drive-disconnect').hidden = !connected;
  $('drive-sync').disabled = syncing;
  state.className = 'state' + (m.driveError ? ' error' : '');
  state.textContent = syncing ? 'Syncing…'
    : m.driveError ? m.driveError
    : connected && !hasDriveToken() ? 'Google signed you out after an hour. Click Sync now to continue.'
    : connected ? (m.lastSync ? `Connected. Last synced ${ago(m.lastSync)}.` : 'Connected.')
    : 'Not connected. Your feeds are only saved on this device.';
}

// ---------- Browser proxy ----------

function secretKey() {
  if (config.proxy) return config.proxy.key;
  let { pendingKey } = meta();
  if (!pendingKey) setMeta({ pendingKey: (pendingKey = newKey()) });
  return pendingKey;
}

function openProxy() {
  renderProxy();
  $('proxy-result').textContent = '';
  $('proxy-dialog').showModal();
}

function renderProxy(status = 'Connected. Feeds load through your proxy.') {
  const m = meta();
  $('proxy-done').hidden = !config.proxy;
  $('proxy-setup').hidden = !!config.proxy;
  $('proxy-update').hidden = !(config.proxy && m.proxyVersion && m.proxyVersion < PROXY_VERSION);
  $('proxy-status').textContent = status;
  $('proxy-key').textContent = config.proxy ? `Locked with your private key ····${config.proxy.key.slice(-4)}` : '';
  $('proxy-url').value = '';
}
let proxyCode;
async function copyProxyCode(button) {
  const label = button.querySelector('span');
  label.dataset.text ??= label.textContent;
  proxyCode ??= fetch('proxy.gs').then((r) => {
    if (!r.ok) throw new Error();
    return r.text();
  });
  try {
    const code = (await proxyCode).replace("var KEY = '__KEY__';", `var KEY = '${secretKey()}';`);
    await navigator.clipboard.writeText(code);
    label.textContent = 'Copied';
  } catch {
    proxyCode = null;
    label.textContent = 'Couldn’t copy, try again';
  }
  setTimeout(() => { label.textContent = label.dataset.text; }, 2500);
}

async function testProxy() {
  const out = $('proxy-result');
  const url = $('proxy-url').value.trim().replace(/\/dev$/, '/exec');
  out.className = 'state';
  if (!proxyUrlValid(url)) {
    out.className = 'state error';
    out.textContent = 'Paste the Apps Script Web app URL (ends with /exec).';
    return;
  }
  const proxy = { url, key: secretKey() };
  const sample = feedUrl(SAMPLE_FEED);
  out.textContent = 'Testing…';
  $('proxy-test').disabled = true;
  try {
    const res = await callProxy(proxy, [sample], 3);
    if (res.error === PROXY_BAD_KEY) throw new Error('Wrong key. Copy the code again, save, and deploy a new version.');
    if (res.error) throw new Error(res.error);
    const feed = res.feeds?.[sample];
    if (!feed || feed.error) throw new Error(feed?.error || 'Your proxy answered, but couldn’t load test headlines.');
    config.proxy = proxy;
    setMeta({ proxyVersion: res.v, pendingKey: null });
    commit();
    renderProxy(`Connected — loaded ${feed.items.length} test headlines.`);
    refresh(true);
  } catch (e) {
    out.className = 'state error';
    out.textContent = e.message;
  } finally {
    $('proxy-test').disabled = false;
  }
}

// ---------- Wiring ----------

function init() {
  fillSelect($('f-region'), REGIONS);
  fillSelect($('f-when'), WINDOWS);

  $('drive').onclick = () => { renderDrive(); $('drive-dialog').showModal(); };

  document.querySelectorAll('dialog').forEach((d) => {
    d.addEventListener('click', (e) => { if (e.target === d) d.close(); });
  });

  const form = $('feed-form');
  form.addEventListener('input', () => updateFeedForm());
  $('f-input').addEventListener('input', () => {
    const pasted = feedFromLink($('f-input').value.trim());
    if (pasted?.type === 'topic') {
      $('f-input').value = pasted.query;
      $('f-region').value = pasted.region;
      $('f-when').value = pasted.when;
      updateFeedForm();
    }
  });
  $('f-preview-btn').onclick = preview;
  $('f-up').onclick = () => moveFeed(-1);
  $('f-down').onclick = () => moveFeed(1);
  $('f-delete').onclick = () => {
    const feed = config.feeds.find((f) => f.id === editingId);
    if (!feed || !confirm(`Delete “${feed.name}”?`)) return;
    config.feeds = config.feeds.filter((f) => f.id !== editingId);
    $('feed-dialog').close();
    commit();
  };
  form.addEventListener('submit', (e) => {
    if (e.submitter?.value !== 'save') return;
    const fields = formFeed();
    const feed = cleanFeed({ ...fields, id: editingId || undefined });
    if (!feed) {
      e.preventDefault();
      showFormError(fields);
      return;
    }
    const i = config.feeds.findIndex((f) => f.id === editingId);
    if (i >= 0) {
      const changed = feedUrl(config.feeds[i]) !== feedUrl(feed);
      config.feeds[i] = feed;
      commit();
      if (changed) { saveItems(feed.id, null); refresh(true); }
    } else {
      addFeed(feed);
    }
  });

  $('drive-connect').onclick = () => sync(true);
  $('drive-sync').onclick = () => sync(true);
  $('drive-disconnect').onclick = async () => {
    await (await loadDrive()).disconnect();
    setMeta({ driveConnected: false, lastSync: null, driveError: null });
    render();
    renderDrive();
  };
  document.querySelectorAll('[data-copy]').forEach((b) => { b.onclick = () => copyProxyCode(b); });
  $('proxy-test').onclick = testProxy;
  $('proxy-url').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { e.preventDefault(); testProxy(); }
  });
  $('proxy-remove').onclick = () => {
    if (!confirm('Remove the proxy? Google News topics will stop loading.')) return;
    delete config.proxy;
    commit();
    renderProxy();
  };

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState !== 'visible') return;
    if (hasDriveToken()) sync();
    refresh();
  });
  // Picks up changes made on other devices while this tab stays open.
  setInterval(() => { if (document.visibilityState === 'visible' && hasDriveToken()) sync(); }, PULL_EVERY);
  // Another tab changed the config.
  addEventListener('storage', (e) => {
    if (e.key === 'rssignal:config') { config = loadConfig(); render(); }
  });

  render();
  refresh();
  if (GOOGLE_CLIENT_ID && meta().driveConnected && hasDriveToken()) sync();
  if ('serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('sw.js');
}

init();
