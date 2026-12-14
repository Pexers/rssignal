// Local persistence. localStorage is synchronous, so cached headlines render on the first paint,
// and an in-memory cache avoids reparsing JSON on every feed switch.
import { emptyConfig, cleanConfig } from '../core/rssignal.mjs';

const CONFIG = 'rssignal:config';
const ITEMS = 'rssignal:items:';
const META = 'rssignal:meta';
const READ = 'rssignal:read';

const itemsCache = new Map();
let readCache;
let metaCache;

export function invalidateCache(key = null) {
  if (key === null) {
    itemsCache.clear();
    readCache = undefined;
    metaCache = undefined;
  } else if (key.startsWith(ITEMS)) {
    itemsCache.delete(key.slice(ITEMS.length));
  } else if (key === READ) {
    readCache = undefined;
  } else if (key === META) {
    metaCache = undefined;
  }
}

export function loadConfig() {
  try { return cleanConfig(JSON.parse(localStorage.getItem(CONFIG))); } catch { return emptyConfig(); }
}

export function saveConfig(config) {
  localStorage.setItem(CONFIG, JSON.stringify(config));
}

/** {items, title, fetched, error, needsProxy} for a feed, or null. */
export function loadItems(id) {
  if (itemsCache.has(id)) return itemsCache.get(id);
  let value = null;
  try { value = JSON.parse(localStorage.getItem(ITEMS + id)); } catch { value = null; }
  itemsCache.set(id, value);
  return value;
}

export function saveItems(id, entry) {
  itemsCache.set(id, entry ?? null);
  try {
    if (entry == null) localStorage.removeItem(ITEMS + id);
    else localStorage.setItem(ITEMS + id, JSON.stringify(entry));
  } catch {
    // Storage full: the cache is disposable, the config isn't.
    clearItems();
  }
}

/** Removes cached items, except for the given feed ids. */
export function clearItems(keep = []) {
  const ids = new Set(keep);
  for (const id of itemsCache.keys()) {
    if (!ids.has(id)) itemsCache.delete(id);
  }
  for (let i = localStorage.length - 1; i >= 0; i--) {
    const k = localStorage.key(i);
    if (k && k.startsWith(ITEMS) && !ids.has(k.slice(ITEMS.length))) localStorage.removeItem(k);
  }
}

/** Links of headlines opened on this device, newest first. */
export function loadRead() {
  if (readCache !== undefined) return readCache;
  try { readCache = JSON.parse(localStorage.getItem(READ)) || []; } catch { readCache = []; }
  return readCache;
}

export function saveRead(links) {
  readCache = links;
  localStorage.setItem(READ, JSON.stringify(links));
}

/** Small device-only state: selected feed, last sync, proxy check result. */
export function meta() {
  if (metaCache !== undefined) return metaCache;
  try { metaCache = JSON.parse(localStorage.getItem(META)) || {}; } catch { metaCache = {}; }
  return metaCache;
}

export function setMeta(patch) {
  metaCache = { ...meta(), ...patch };
  localStorage.setItem(META, JSON.stringify(metaCache));
}
