import { GOOGLE_CLIENT_ID } from './config.js';
import {
  languages, sorts, maxItemOptions, refreshOptions, languageLabel, defaultLanguage, sortLabel,
  feedUrl, feedPage, feedFromLink, isUrlInput, feedFromInput, cleanFeed, titledFeed, touch,
  mergeConfigs, proxyUrlValid, proxyKey as newKey, visibleItems, hideSource, unhideSource, addRead, removeRead,
} from './core/rssignal.mjs';
import { loadConfig, saveConfig, loadItems, saveItems, clearItems, meta, setMeta, loadRead, saveRead, invalidateCache } from './lib/store.js';
import { fetchFeeds, callProxy, PROXY_VERSION, PROXY_BAD_KEY } from './lib/fetch.js';

const EDIT_DEBOUNCE = 5 * 1000;
const GRACE_MS = 60 * 1000;
const LIVE_TICK = 60 * 1000;
const LANGUAGES = languages();
const SORTS = sorts();
const MAX_ITEMS = maxItemOptions();
const REFRESH_MINUTES = refreshOptions();
const DEVICE_LANG = defaultLanguage(navigator.language || '');
const SAMPLE_FEED = { type: 'topic', query: 'weather', lang: 'en-US', sort: 'date' };
const HAS_LANG_PARAM = /[?&](hl|gl|ceid)=/i;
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
let refreshAgain = false;
let refreshAgainForce = false;
let syncing = false;
let syncTimer;
let syncAgain = false;
let editingId = null;
let editingOriginal = null;
let nameEdited = false;
let topicLang = DEVICE_LANG;
let topicSort = 'date';
let itemMenu = null;
// Created once and moved into each feed header, so a render mid-refresh doesn't cut the spin animation.
const refreshButton = el('button', { type: 'button', id: 'refresh', className: 'pill-btn', title: 'Refresh', ariaLabel: 'Refresh', onclick: async () => { if (canAutoSync()) await sync(); refresh(true); } }, icon('refresh'));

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
  renderAppMenu();
}

function renderAppMenu() {
  const hiddenBadge = $('menu-hidden-badge');
  hiddenBadge.hidden = !config.hidden.length;
  hiddenBadge.textContent = String(config.hidden.length);
  $('menu-proxy-badge').hidden = !config.proxy;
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
      ? el('span', { className: 'feed-warn', title: 'Couldn’t load' }, icon('warn'))
      : entry?.items?.length ? el('span', { className: 'feed-count', textContent: String(visibleItems(config, f.id, entry.items).length) }) : null;
    const handle = el('span', { className: 'drag', title: 'Drag to reorder', onpointerdown: (e) => dragFeed(e, b) }, icon('drag'));
    handle.onclick = (e) => { e.stopPropagation(); e.preventDefault(); };
    const b = el('button', { type: 'button', className: 'feed' + (f === current ? ' active' : ''), title: f.name },
      handle,
      el('span', { className: 'feed-name', textContent: f.name }),
      badge);
    b.dataset.id = f.id;
    b.setAttribute('aria-current', f === current ? 'true' : 'false');
    b.setAttribute('aria-keyshortcuts', 'Alt+ArrowUp Alt+ArrowDown');
    b.onclick = () => selectFeed(f.id);
    b.onkeydown = (e) => {
      const delta = e.altKey ? { ArrowUp: -1, ArrowDown: 1 }[e.key] : 0;
      if (delta) { e.preventDefault(); moveFeed(f.id, delta); }
    };
    return b;
  });
  const label = el('span', { className: 'feeds-label', textContent: 'Feeds' });
  const list = el('div', { className: 'feeds-list' }, ...buttons);
  const add = el('button', { type: 'button', className: 'feed add', onclick: () => openFeedDialog(null) }, icon('plus'), el('span', { textContent: 'Add feed' }));
  nav.replaceChildren(label, list, add);
  nav.querySelector('.active')?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
}

function selectFeed(id) {
  setMeta({ selected: id });
  for (const b of $('feeds').querySelectorAll('.feed[data-id]')) {
    const active = b.dataset.id === id;
    b.classList.toggle('active', active);
    b.setAttribute('aria-current', active ? 'true' : 'false');
    if (active) b.scrollIntoView({ block: 'nearest', inline: 'nearest' });
  }
  renderMain();
}

function confirmAction({ title, message, confirmLabel }) {
  const d = $('confirm-dialog');
  $('confirm-title').textContent = title;
  $('confirm-message').replaceChildren(...(Array.isArray(message) ? message : [message]));
  $('confirm-ok').textContent = confirmLabel;
  return new Promise((resolve) => {
    d.addEventListener('close', () => resolve(d.returnValue === 'ok'), { once: true });
    d.returnValue = 'cancel';
    d.showModal();
  });
}

/** Remembers an opened headline and shows its check mark. */
function markRead(li, link) {
  saveRead(addRead(loadRead(), link));
  li.classList.add('read');
}

function moveFeed(id, delta) {
  const i = config.feeds.findIndex((f) => f.id === id);
  const j = i + delta;
  if (i < 0 || j < 0 || j >= config.feeds.length) return;
  config.feeds.splice(j, 0, config.feeds.splice(i, 1)[0]);
  commit();
  $('feeds').querySelector(`[data-id="${CSS.escape(id)}"]`)?.focus();
}

/** Drags a sidebar row by its handle; the rows below or above slide out of the way. */
function dragFeed(e, row) {
  if (e.button !== 0) return;
  e.preventDefault();
  const list = row.parentElement;
  const handle = e.currentTarget;
  handle.setPointerCapture(e.pointerId);
  row.classList.add('dragging');
  const slide = (move) => {
    const before = new Map([...list.children].map((r) => [r, r.getBoundingClientRect().top]));
    move();
    for (const [r, top] of before) {
      const dy = top - r.getBoundingClientRect().top;
      if (dy && r !== row) r.animate({ transform: [`translateY(${dy}px)`, 'none'] }, { duration: 140, easing: 'ease-out' });
    }
  };
  handle.onpointermove = (ev) => {
    const prev = row.previousElementSibling;
    const next = row.nextElementSibling;
    const mid = (r) => { const b = r.getBoundingClientRect(); return b.top + b.height / 2; };
    // Always move the neighbour: detaching the dragged row would drop its pointer capture.
    if (prev && ev.clientY < mid(prev)) slide(() => list.insertBefore(prev, row.nextElementSibling));
    else if (next && ev.clientY > mid(next)) slide(() => list.insertBefore(next, row));
  };
  handle.onlostpointercapture = () => {
    handle.onpointermove = handle.onlostpointercapture = null;
    row.classList.remove('dragging');
    const order = [...list.children].map((r) => r.dataset.id);
    if (order.join() === config.feeds.map((f) => f.id).join()) return;
    config.feeds = order.map((id) => config.feeds.find((f) => f.id === id));
    commit();
  };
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
    ? `Google News · ${languageLabel(feed.lang)} · ${sortLabel(feed.sort)}`
    : new URL(feed.url).hostname.replace(/^www\./, '');
  const head = el('div', { className: 'feed-head' },
    el('div', { className: 'feed-head-text' },
      el('div', { className: 'feed-title' },
        el('span', { className: 'live-dot', ariaHidden: 'true' }),
        el('h2', { textContent: feed.name })),
      el('p', { className: 'feed-meta' }, source,
        entry?.fetched ? el('span', { className: 'feed-updated', textContent: ` · updated ${ago(entry.fetched)}` }) : null,
        ...(config.proxy ? [' · ', el('button', { type: 'button', className: 'link', textContent: 'via proxy', title: 'Proxy settings', onclick: openProxy })] : []))),
    el('div', { className: 'head-actions' },
      el('div', { className: 'pill-group' },
        el('a', { className: 'pill-seg', href: feedPage(feed), target: '_blank', rel: 'noopener', title: 'Open website', ariaLabel: 'Open website' }, icon('external')),
        el('span', { className: 'pill-sep', ariaHidden: 'true' }),
        el('button', { type: 'button', className: 'pill-seg', title: 'Edit feed', ariaLabel: 'Edit feed', onclick: () => openFeedDialog(feed) }, icon('edit'))),
      refreshButton));

  const parts = [head];
  if (entry?.needsProxy) {
    parts.push(el('div', { className: 'notice' },
      el('p', {}, el('strong', { textContent: 'Proxy needed. ' }),
        feed.type === 'topic' ? 'Google News' : 'This site',
        ' doesn’t allow direct browser requests. Set up your own Google Apps Script proxy to load it.'),
      el('button', { type: 'button', className: 'btn primary', textContent: 'Set up proxy', onclick: openProxy })));
  } else if (entry?.error) {
    const check = config.proxy ? [' ', el('button', { type: 'button', className: 'link', textContent: 'Check proxy', onclick: openProxy })] : [];
    parts.push(el('div', { className: 'notice error' }, el('p', {}, entry.error, ...check)));
  }
  const items = visibleItems(config, feed.id, entry?.items || []);
  if (items.length) {
    const list = el('ol', { className: 'items' });
    const frag = document.createDocumentFragment();
    const read = new Set(loadRead());
    items.forEach((it) => {
      const metaRow = (it.s || it.d) ? el('div', { className: 'item-meta' },
        it.s ? el('span', { className: 'source-pill', textContent: it.s }) : null,
        it.d ? el('span', { className: 'item-time', textContent: ago(it.d) }) : null) : null;
      const li = el('li', { className: read.has(it.l) ? 'item read' : 'item' },
        el('a', { className: 'item-link', href: it.l, target: '_blank', rel: 'noopener noreferrer', onclick: () => markRead(li, it.l), onauxclick: (e) => { if (e.button === 1) markRead(li, it.l); } },
          el('span', { className: 'title', textContent: it.t })),
        metaRow,
        el('button', {
          type: 'button', className: 'icon-btn more', title: 'More options', ariaLabel: 'More options',
          onclick: (e) => openItemMenu(e.currentTarget, feed, it, li),
        }, icon('menu')),
        el('span', { className: 'read-mark', title: 'Read' }, icon('check')));
      li.dataset.source = it.s || '';
      frag.append(li);
    });
    list.append(frag);
    parts.push(list);
  } else if (!entry) {
    parts.push(el('p', { className: 'muted center', textContent: refreshing ? 'Loading headlines…' : 'Not loaded yet.' }));
  } else if (!entry.error && !entry.needsProxy) {
    const text = entry.items.length
      ? 'Every headline here is from a source you hid.'
      : 'No headlines right now.';
    parts.push(el('p', { className: 'muted center', textContent: text }));
  }
  main.replaceChildren(...parts);
}

function welcome() {
  const ideas = ['World news', 'Technology', 'Climate change', 'Football', 'Science'];
  return el('div', { className: 'welcome' },
    el('h2', { textContent: 'Follow any news topic' }),
    el('p', { className: 'muted', textContent: 'Pick a topic below, or add your own news link. Connect Google Drive to keep the same list on all your devices.' }),
    el('div', { className: 'chips' }, ...ideas.map((q) => el('button', {
      type: 'button', className: 'chip', textContent: q,
      onclick: () => addFeed({ type: 'topic', query: q, name: q, lang: 'en-US', sort: 'date' }),
    }))),
    el('button', { type: 'button', className: 'btn primary welcome-cta', onclick: () => openFeedDialog(null) }, icon('plus'), 'Add feed'));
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

function refreshTimestamps() {
  const feed = selected();
  const updated = document.querySelector('.feed-updated');
  const fetched = feed && loadItems(feed.id)?.fetched;
  if (updated && fetched) updated.textContent = ` · updated ${ago(fetched)}`;
}

// ---------- Loading ----------

function refreshMs() {
  return (config.settings?.refreshMinutes || 60) * 60 * 1000;
}

function staleLimit() {
  return Math.max(GRACE_MS, refreshMs() - GRACE_MS);
}

function isFeedStale(id, limit, now) {
  const e = loadItems(id);
  if (!e) return true;
  const last = Math.max(e.fetched || 0, e.attempted || 0);
  return !last || now - last >= limit;
}

async function refresh(force = false) {
  if (!config.feeds.length) return;
  if (refreshing) {
    refreshAgain = true;
    refreshAgainForce ||= force;
    return;
  }
  const now = Date.now();
  const limit = staleLimit();
  const stale = force ? [...config.feeds] : config.feeds.filter((f) => isFeedStale(f.id, limit, now));
  if (!stale.length) return;
  refreshing = true;
  spin(true);
  try {
    const attemptAt = Date.now();
    const fetchedUrls = new Map(stale.map((f) => [f.id, feedUrl(f)]));
    const { results, proxyVersion } = await fetchFeeds(stale, config.proxy);
    const currentById = new Map(config.feeds.map((f) => [f.id, feedUrl(f)]));
    for (const [id, r] of results) {
      if (currentById.get(id) !== fetchedUrls.get(id)) continue;
      const prev = loadItems(id);
      const failed = !!(r.error || r.needsProxy);
      // On a failed refresh keep showing the last good headlines, with the error.
      const items = r.items.length || !prev ? r.items : prev.items;
      const fetched = failed ? (prev?.fetched || 0) : Date.now();
      saveItems(id, { ...r, items, fetched, attempted: failed ? attemptAt : fetched });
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
    if (refreshAgain) {
      const nextForce = refreshAgainForce;
      refreshAgain = false;
      refreshAgainForce = false;
      refresh(nextForce);
    }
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
  if (meta().driveConnected) setMeta({ driveDirty: true });
  render();
  scheduleSync();
}

function addFeed(fields) {
  const feed = cleanFeed(fields);
  if (!feed) return;
  config.feeds.push(feed);
  setMeta({ selected: feed.id });
  commit();
  refresh(false);
}

function fillSelect(select, options) {
  select.replaceChildren(...options.map((o) => el('option', { value: o.id, textContent: o.label })));
}

const isGoogle = () => $('f-google').checked;

function baseFormFeed() {
  return feedFromInput($('f-input').value, isGoogle(), topicLang, topicSort, editingId || undefined, '');
}

function topicName(base) {
  if (!base) return '';
  if (editingOriginal?.type === 'topic' && $('f-input').value.trim() === editingOriginal.text) return editingOriginal.name;
  return base.name;
}

function formFeed() {
  const base = baseFormFeed();
  if (!base) return null;
  const name = isGoogle() && !nameEdited ? topicName(base) : $('f-name').value;
  return cleanFeed({ ...base, id: editingId || undefined, name });
}

function applyKind(google) {
  $(google ? 'f-google' : 'f-rss').checked = true;
  $('f-name').value = '';
  nameEdited = false;
}

function updateFeedForm({ keepPreview = false } = {}) {
  const google = isGoogle();
  const raw = $('f-input').value;
  const base = baseFormFeed();
  $('f-input-label').textContent = google ? 'Topic' : 'Feed URL';
  $('f-input').placeholder = google ? 'Climate change' : 'https://…';
  $('f-input').inputMode = google ? 'text' : 'url';
  const invalid = !google && raw.trim() && !base;
  const hint = $('f-hint');
  hint.className = 'hint' + (invalid ? ' error' : '');
  hint.textContent = google ? 'Words to search, like on Google' : invalid ? 'Enter a valid URL, like example.com/rss' : 'Address of an RSS or Atom feed';

  $('f-lang').disabled = !google;
  $('f-lang').value = google ? topicLang : DEVICE_LANG;
  $('f-sort').disabled = !google;
  $('f-sort').value = google ? topicSort : 'date';

  const nameInput = $('f-name');
  const locked = google && !nameEdited;
  if (locked) nameInput.value = topicName(base);
  nameInput.disabled = locked;
  nameInput.placeholder = google ? 'Same as the topic' : 'Feed title';
  $('f-name-edit').hidden = !locked;
  $('f-name-edit').disabled = !base;
  $('f-save').disabled = !base;
  $('f-preview-btn').disabled = !base;
  if (!keepPreview) $('f-preview').hidden = true;
  $('f-error').hidden = true;
}

/** Typing: a pasted Google link fills in the topic; a URL in Google mode switches to RSS. */
function onFeedInput() {
  const text = $('f-input').value;
  const topic = feedFromLink(text.trim());
  if (topic?.type === 'topic') {
    if (!isGoogle()) applyKind(true);
    $('f-input').value = topic.query;
    if (HAS_LANG_PARAM.test(text)) topicLang = topic.lang || DEVICE_LANG;
    $('f-lang').value = topicLang;
    topicSort = topic.sort || 'date';
    $('f-sort').value = topicSort;
  } else if (isGoogle() && isUrlInput(text)) {
    applyKind(false);
  }
  updateFeedForm();
}

function openFeedDialog(feed) {
  editingId = feed?.id || null;
  const initialText = feed ? (feed.type === 'topic' ? feed.query : feed.url) : '';
  editingOriginal = feed ? { type: feed.type, text: initialText.trim(), name: feed.name } : null;
  nameEdited = false;
  const google = feed?.type === 'topic';
  $(google ? 'f-google' : 'f-rss').checked = true;

  $('feed-dialog-title').textContent = feed ? 'Edit feed' : 'Add feed';
  $('f-delete').hidden = !feed;
  $('f-input').value = initialText;
  $('f-name').value = feed?.type === 'url' ? feed.name : '';
  topicLang = feed?.type === 'topic' ? (feed.lang || DEVICE_LANG) : DEVICE_LANG;
  $('f-lang').value = topicLang;
  topicSort = feed?.type === 'topic' ? (feed.sort || 'date') : 'date';
  $('f-sort').value = topicSort;
  updateFeedForm();
  $('feed-dialog').showModal();
  $('f-input').focus();
}

/** Explains why the form has no valid feed yet. */
function showFormError() {
  $('f-error').hidden = false;
  $('f-error').textContent = isGoogle() ? 'Enter a topic.' : 'Enter a valid URL, like example.com/rss.';
  $('f-input').focus();
}

async function preview() {
  const feed = formFeed();
  const box = $('f-preview');
  if (!feed) return showFormError();
  box.hidden = false;
  box.replaceChildren(el('p', { className: 'muted', textContent: 'Loading…' }));
  const { results } = await fetchFeeds([feed], config.proxy);
  const r = results.get(feed.id);
  const shown = r.items?.length ? visibleItems({ ...config, feeds: [feed], hidden: [] }, feed.id, r.items).slice(0, 5) : [];
  if (r.needsProxy) box.replaceChildren(el('p', { className: 'muted', textContent: 'Can’t preview this without a proxy, but you can still save it.' }));
  else if (r.error) box.replaceChildren(el('p', { className: 'error', textContent: r.error }));
  else if (!shown.length) box.replaceChildren(el('p', { className: 'muted', textContent: 'No headlines found.' }));
  else box.replaceChildren(el('ul', {}, ...shown.map((it) => el('li', { textContent: it.t }))));
}

// ---------- Hidden sources ----------

function positionPopover(menu, anchor, align = 'end') {
  if (!menu.matches(':popover-open')) menu.showPopover();
  const r = anchor.getBoundingClientRect();
  const spaceBelow = innerHeight - r.bottom - 8;
  const spaceAbove = r.top - 8;
  const below = menu.offsetHeight + 6 <= spaceBelow || spaceBelow >= spaceAbove;
  const x = align === 'start' ? r.left : r.right - menu.offsetWidth;
  const y = below ? r.bottom + 6 : r.top - menu.offsetHeight - 6;
  menu.style.left = `${Math.max(8, Math.min(x, innerWidth - menu.offsetWidth - 8))}px`;
  menu.style.top = `${Math.max(8, Math.min(y, innerHeight - menu.offsetHeight - 8))}px`;
}

function openAppMenu(button) {
  const menu = $('app-menu');
  if (menu.matches(':popover-open')) { menu.hidePopover(); return; }
  positionPopover(menu, button, 'end');
  $('menu-settings').focus();
}

function renderChoices(box, values, selectedValue, label, onSelect) {
  box.replaceChildren(...values.map((v) => {
    const btn = el('button', {
      type: 'button',
      className: 'choice' + (v === selectedValue ? ' active' : ''),
      textContent: label(v),
      onclick: () => onSelect(v),
    });
    btn.setAttribute('aria-pressed', v === selectedValue ? 'true' : 'false');
    return btn;
  }));
}

function openSettings() {
  renderSettings();
  $('settings-dialog').showModal();
}

function renderSettings() {
  const s = config.settings || { maxItems: 20, refreshMinutes: 60 };
  renderChoices($('s-max-items'), MAX_ITEMS, s.maxItems, (n) => String(n), (n) => {
    config = { ...config, settings: { ...s, maxItems: n } };
    commit();
    renderSettings();
  });
  renderChoices($('s-refresh'), REFRESH_MINUTES, s.refreshMinutes, (m) => (m < 60 ? `${m} min` : `${m / 60} h`), (m) => {
    config = { ...config, settings: { ...s, refreshMinutes: m } };
    commit();
    renderSettings();
  });
}

function openItemMenu(button, feed, item, li, align = 'end') {
  const menu = $('item-menu');
  const read = li.classList.contains('read');
  itemMenu = { button, feed, item, li, read, align };
  $('item-menu-main').hidden = false;
  $('item-menu-hide').hidden = true;
  $('item-share').hidden = typeof navigator.share !== 'function';
  $('item-read-label').textContent = read ? 'Mark as unread' : 'Mark as read';
  const hasSource = Boolean(item.s);
  $('item-hide-sep').hidden = !hasSource;
  $('item-hide').hidden = !hasSource;
  $('item-hide-label').textContent = hasSource ? `Hide ${item.s}` : '';
  positionPopover(menu, button, align);
  ($('item-share').hidden ? $('item-copy') : $('item-share')).focus();
}

function showHideStep() {
  if (!itemMenu?.item.s) return;
  const { button, feed, item, align } = itemMenu;
  $('hide-source').textContent = item.s;
  $('hide-feed').textContent = `In ${feed.name}`;
  $('item-menu-main').hidden = true;
  $('item-menu-hide').hidden = false;
  positionPopover($('item-menu'), button, align);
  $('hide-feed').focus();
}

/** Hides a source, fading its headlines out first so the change is easy to see. */
async function hide(everywhere) {
  $('item-menu').hidePopover();
  if (!itemMenu?.item.s) return;
  const { feed, item } = itemMenu;
  const source = item.s;
  itemMenu = null;
  const rows = [...document.querySelectorAll('.items .item')].filter((li) => li.dataset.source === source);
  if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
    await Promise.all(rows.map((li) => li.animate(
      [{ opacity: 1, transform: 'none' }, { opacity: 0, transform: 'scale(0.97)' }],
      { duration: 180, easing: 'ease-in', fill: 'forwards' },
    ).finished));
  }
  config = hideSource(config, source, everywhere ? null : feed.id);
  commit();
}

function openHidden() {
  renderHidden();
  $('hidden-dialog').showModal();
}

function renderHidden() {
  const names = new Map(config.feeds.map((f) => [f.id, f.name]));
  $('hidden-list').replaceChildren(...config.hidden.map((h) => el('li', {},
    el('div', {}, el('strong', { textContent: h.source }), el('span', { className: 'muted', textContent: h.feed ? `In ${names.get(h.feed)}` : 'In all feeds' })),
    el('button', {
      type: 'button', className: 'btn', textContent: 'Unhide',
      onclick: () => {
        config = unhideSource(config, h.source, h.feed ?? null);
        commit();
        renderHidden();
      },
    }))));
  $('hidden-desc').hidden = config.hidden.length === 0;
  $('hidden-empty').hidden = config.hidden.length > 0;
}

// ---------- Google Drive ----------

let drive;
const loadDrive = () => (drive ??= import('./lib/drive.js'));
const hasDriveToken = () => {
  try { const t = JSON.parse(localStorage.getItem('rssignal:drive-token')); return !!t && t.expires > Date.now() + 60000; } catch { return false; }
};

function canAutoSync() {
  const m = meta();
  return !!(GOOGLE_CLIENT_ID && m.driveConnected && hasDriveToken());
}

async function sync(interactive = false) {
  if (!GOOGLE_CLIENT_ID) return;
  if (syncing) { syncAgain = true; return; }
  clearTimeout(syncTimer);
  const d = await loadDrive();
  syncing = true;
  renderDriveButton();
  renderDrive();
  try {
    if (!d.hasToken()) {
      if (!interactive) return;
      await d.connect(GOOGLE_CLIENT_ID, !meta().driveConnected);
    }
    const local = config;
    const remote = await d.readRemote();
    if (config !== local) { syncAgain = true; return; }
    const before = JSON.stringify(local.feeds);
    const beforeById = new Map(local.feeds.map((f) => [f.id, feedUrl(f)]));
    const { config: next, push } = mergeConfigs(local, remote, !meta().lastSync);
    if (push) await d.writeRemote(next);
    if (config !== local) { syncAgain = true; return; }
    config = next;
    saveConfig(config);
    setMeta({ driveConnected: true, lastSync: Date.now(), driveDirty: false, driveError: null });
    if (JSON.stringify(config.feeds) !== before) {
      clearItems(config.feeds.map((f) => f.id));
      for (const f of config.feeds) {
        if (beforeById.has(f.id) && beforeById.get(f.id) !== feedUrl(f)) saveItems(f.id, null);
      }
      refresh(false);
    }
  } catch (e) {
    const msg = e instanceof TypeError || e instanceof SyntaxError || !e?.message
      ? 'Couldn’t sync with Google Drive.'
      : e.message;
    setMeta({ driveError: msg });
  } finally {
    syncing = false;
    render();
    renderDrive();
    if (syncAgain) { syncAgain = false; scheduleSync(); }
  }
}

function scheduleSync() {
  if (!GOOGLE_CLIENT_ID || !meta().driveConnected || !hasDriveToken()) return;
  clearTimeout(syncTimer);
  syncTimer = setTimeout(() => sync(), EDIT_DEBOUNCE);
}

function syncTime(t) {
  if (!t) return 'Not synced yet';
  return Math.abs(Date.now() - t) < 60_000 ? 'Just now' : ago(t);
}

function setStatus(id, tone, label) {
  const s = $(id);
  s.className = 'status-pill' + (tone ? ` ${tone}` : '');
  s.lastElementChild.textContent = label;
}

function renderDrive() {
  const m = meta();
  const connected = !!m.driveConnected;
  const expired = connected && !hasDriveToken();
  const isSynced = connected && !expired && !m.driveError && !syncing && !m.driveDirty && !!m.lastSync;
  $('drive-close').hidden = expired;
  $('drive-disconnect').hidden = !connected;
  $('drive-connect').hidden = connected && !expired;
  $('drive-connect').disabled = syncing;
  $('drive-connect').textContent = syncing ? 'Syncing…' : expired ? 'Sign in' : 'Connect';

  if (syncing) setStatus('drive-status', 'busy', 'Syncing…');
  else if (m.driveError) setStatus('drive-status', 'error', 'Sync error');
  else if (expired) setStatus('drive-status', '', 'Sign-in needed');
  else if (isSynced) setStatus('drive-status', 'ok', 'Synced');
  else if (connected) setStatus('drive-status', '', 'Not synced');
  else setStatus('drive-status', '', 'Not connected');

  $('drive-detail-label').textContent = connected ? 'Last sync' : 'Storage';
  const detail = $('drive-detail');
  detail.textContent = connected ? syncTime(m.lastSync) : 'This device only';
  detail.className = 'status-value' + (connected && m.lastSync ? '' : ' muted');

  const state = $('drive-state');
  state.className = 'state' + (m.driveError ? ' error' : expired ? ' muted' : '');
  state.textContent = m.driveError
    ? m.driveError
    : expired && !syncing
      ? (m.driveDirty ? 'You have unsynced changes. Sign in to sync them.' : 'Session expired. Sign in to keep syncing.')
      : '';
}

// ---------- Browser proxy ----------

function secretKey() {
  if (config.proxy) return config.proxy.key;
  let { pendingKey } = meta();
  if (!pendingKey) setMeta({ pendingKey: (pendingKey = newKey()) });
  return pendingKey;
}

function shortProxyUrl(url) {
  const m = /^https:\/\/([^/]+)\/macros\/s\/([^/]+)\/exec$/i.exec(url);
  if (!m) return url;
  const id = m[2];
  return `${m[1]}/…/${id.length > 12 ? `${id.slice(0, 6)}…${id.slice(-4)}` : id}/exec`;
}

function openProxy() {
  renderProxy();
  $('proxy-result').textContent = '';
  $('proxy-done-result').textContent = '';
  $('proxy-done-result').className = 'state';
  $('proxy-dialog').showModal();
}

function setProxyStatus(ok, label) {
  setStatus('proxy-status', ok ? 'ok' : 'error', label);
}

function renderProxy(message = '', ok = true) {
  const m = meta();
  $('proxy-done').hidden = !config.proxy;
  $('proxy-setup').hidden = !!config.proxy;
  $('proxy-update').hidden = !(config.proxy && m.proxyVersion && m.proxyVersion < PROXY_VERSION);
  setProxyStatus(ok, ok ? 'Connected' : 'Error');
  const endpoint = $('proxy-endpoint');
  endpoint.textContent = config.proxy ? shortProxyUrl(config.proxy.url) : '';
  endpoint.title = config.proxy ? config.proxy.url : '';
  $('proxy-key').textContent = config.proxy ? `····${config.proxy.key.slice(-4)}` : '';
  const doneResult = $('proxy-done-result');
  doneResult.className = 'state' + (message ? (ok ? ' ok' : ' error') : '');
  doneResult.textContent = message;
  $('proxy-url').value = '';
}
let proxyCode;
async function copyProxyCode(button) {
  const label = button.querySelector('span');
  const use = button.querySelector('use');
  label.dataset.text ??= label.textContent;
  clearTimeout(button._copyTimer);
  proxyCode ??= fetch('proxy.gs').then((r) => {
    if (!r.ok) throw new Error();
    return r.text();
  });
  try {
    const code = (await proxyCode).replace("var KEY = '__KEY__';", `var KEY = '${secretKey()}';`);
    await navigator.clipboard.writeText(code);
    use?.setAttribute('href', '#i-check');
    button.classList.add('copied');
    label.textContent = 'Copied';
  } catch {
    proxyCode = null;
    use?.setAttribute('href', '#i-copy');
    button.classList.remove('copied');
    label.textContent = 'Couldn’t copy, try again';
  }
  button._copyTimer = setTimeout(() => {
    use?.setAttribute('href', '#i-copy');
    button.classList.remove('copied');
    label.textContent = label.dataset.text;
  }, 2000);
}

async function runProxyTest(proxy) {
  const sample = feedUrl(SAMPLE_FEED);
  const res = await callProxy(proxy, [sample], 3);
  if (res.error === PROXY_BAD_KEY) throw new Error('Wrong key. Copy the code again, save, and deploy a new version.');
  if (res.error) throw new Error(res.error);
  const feed = res.feeds?.[sample];
  if (!feed || feed.error) throw new Error(feed?.error || 'Your proxy answered, but couldn’t load test headlines.');
  return { version: res.v, count: feed.items.length };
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
  out.textContent = 'Testing…';
  $('proxy-test').disabled = true;
  try {
    const { version, count } = await runProxyTest(proxy);
    config.proxy = proxy;
    setMeta({ proxyVersion: version, pendingKey: null });
    commit();
    renderProxy(`Connected — loaded ${count} test headlines.`, true);
    refresh(true);
  } catch (e) {
    out.className = 'state error';
    out.textContent = e.message;
  } finally {
    $('proxy-test').disabled = false;
  }
}

async function checkConnectedProxy() {
  if (!config.proxy) return;
  const out = $('proxy-done-result');
  const btn = $('proxy-check');
  out.className = 'state';
  out.textContent = 'Testing…';
  btn.disabled = true;
  try {
    const { version, count } = await runProxyTest(config.proxy);
    setMeta({ proxyVersion: version });
    renderBanner();
    renderProxy(`Working — loaded ${count} test headlines.`, true);
  } catch (e) {
    renderProxy(e.message, false);
  } finally {
    btn.disabled = false;
  }
}

// ---------- Wiring ----------

function init() {
  fillSelect($('f-lang'), LANGUAGES);
  fillSelect($('f-sort'), SORTS);

  $('drive').onclick = () => { renderDrive(); $('drive-dialog').showModal(); };
  $('app-menu-btn').onclick = (e) => openAppMenu(e.currentTarget);
  $('menu-settings').onclick = () => { $('app-menu').hidePopover(); openSettings(); };
  $('menu-hidden').onclick = () => { $('app-menu').hidePopover(); openHidden(); };
  $('menu-proxy').onclick = () => { $('app-menu').hidePopover(); openProxy(); };
  $('menu-apk').onclick = () => $('app-menu').hidePopover();

  document.querySelectorAll('dialog').forEach((d) => {
    d.addEventListener('click', (e) => { if (e.target === d) d.close(); });
  });

  const form = $('feed-form');
  form.addEventListener('input', (e) => {
    if (e.target === $('f-input') || e.target.name === 'kind' || e.target.tagName === 'SELECT') return;
    updateFeedForm({ keepPreview: e.target === $('f-name') });
  });
  form.addEventListener('change', (e) => {
    if (e.target.name !== 'kind') return;
    applyKind(isGoogle());
    updateFeedForm();
  });
  $('f-lang').addEventListener('change', () => { topicLang = $('f-lang').value; updateFeedForm(); });
  $('f-sort').addEventListener('change', () => { topicSort = $('f-sort').value; updateFeedForm(); });
  $('f-input').addEventListener('input', onFeedInput);
  $('f-name').addEventListener('input', () => { if (isGoogle()) nameEdited = true; });
  $('f-name-edit').onclick = () => {
    const base = baseFormFeed();
    if (!base) return;
    $('f-name').value = topicName(base);
    nameEdited = true;
    updateFeedForm({ keepPreview: true });
    $('f-name').focus();
    $('f-name').select();
  };
  $('f-preview-btn').onclick = preview;
  $('item-share').onclick = () => {
    $('item-menu').hidePopover();
    if (!itemMenu) return;
    const { item } = itemMenu;
    navigator.share?.({ title: item.t, url: item.l }).catch(() => {});
  };
  $('item-copy').onclick = () => {
    $('item-menu').hidePopover();
    if (!itemMenu) return;
    navigator.clipboard?.writeText(itemMenu.item.l).catch(() => {});
  };
  $('item-read').onclick = () => {
    $('item-menu').hidePopover();
    if (!itemMenu) return;
    const { li, item, read } = itemMenu;
    saveRead(read ? removeRead(loadRead(), item.l) : addRead(loadRead(), item.l));
    li.classList.toggle('read', !read);
  };
  $('item-hide').onclick = showHideStep;
  $('hide-back').onclick = () => {
    if (!itemMenu) return;
    $('item-menu-hide').hidden = true;
    $('item-menu-main').hidden = false;
    positionPopover($('item-menu'), itemMenu.button, itemMenu.align);
    $('item-hide').focus();
  };
  $('hide-feed').onclick = () => hide(false);
  $('hide-all').onclick = () => hide(true);
  $('f-delete').onclick = async () => {
    const feed = config.feeds.find((f) => f.id === editingId);
    if (!feed) return;
    const ok = await confirmAction({
      title: 'Delete feed?',
      message: [el('strong', { textContent: feed.name }), ' will be removed from your feeds.'],
      confirmLabel: 'Delete',
    });
    if (!ok) return;
    config.feeds = config.feeds.filter((f) => f.id !== editingId);
    $('feed-dialog').close();
    commit();
  };
  form.addEventListener('submit', (e) => {
    if (e.submitter?.value !== 'save') return;
    const feed = formFeed();
    if (!feed) {
      e.preventDefault();
      showFormError();
      return;
    }
    const i = config.feeds.findIndex((f) => f.id === editingId);
    if (i >= 0) {
      const changed = feedUrl(config.feeds[i]) !== feedUrl(feed);
      config.feeds[i] = feed;
      commit();
      if (changed) { saveItems(feed.id, null); refresh(false); }
    } else {
      addFeed(feed);
    }
  });

  $('drive-connect').onclick = () => sync(true);
  $('drive-disconnect').onclick = async () => {
    clearTimeout(syncTimer);
    await (await loadDrive()).disconnect();
    setMeta({ driveConnected: false, lastSync: null, driveDirty: false, driveError: null });
    render();
    renderDrive();
  };
  document.querySelectorAll('[data-copy]').forEach((b) => { b.onclick = () => copyProxyCode(b); });
  $('proxy-test').onclick = testProxy;
  $('proxy-check').onclick = checkConnectedProxy;
  $('proxy-url').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { e.preventDefault(); testProxy(); }
  });
  $('proxy-remove').onclick = async () => {
    const ok = await confirmAction({
      title: 'Remove proxy?',
      message: 'Google News topics will stop loading.',
      confirmLabel: 'Remove',
    });
    if (!ok) return;
    delete config.proxy;
    commit();
    renderProxy();
  };

  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState !== 'visible') return;
    refreshTimestamps();
    if (!syncing && canAutoSync()) sync();
    refresh();
  });
  addEventListener('online', () => {
    if (GOOGLE_CLIENT_ID && meta().driveConnected && meta().driveDirty && hasDriveToken()) sync();
  });
  // Auto-refreshes stale feeds on the configured interval and keeps relative timestamps fresh.
  setInterval(() => {
    if (document.visibilityState !== 'visible') return;
    refreshTimestamps();
    if (!refreshing) refresh(false);
  }, LIVE_TICK);
  // Another tab changed the config, Drive session, or cached headlines.
  addEventListener('storage', (e) => {
    invalidateCache(e.key);
    if (e.key === 'rssignal:config') { config = loadConfig(); render(); }
    else if (e.key === 'rssignal:drive-token' || e.key === 'rssignal:meta') { renderDriveButton(); renderDrive(); }
    else if (!e.key || e.key.startsWith('rssignal:items:') || e.key === 'rssignal:read') render();
  });

  render();
  refresh();
  if (canAutoSync()) sync();
  if ('serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('sw.js');
}

init();
