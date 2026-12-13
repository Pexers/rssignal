// Local persistence. localStorage is synchronous, so cached headlines render on the first paint.
import { emptyConfig, cleanConfig } from '../core/rssignal.mjs';

const CONFIG = 'rssignal:config';
const ITEMS = 'rssignal:items:';
const META = 'rssignal:meta';

export function loadConfig() {
  try { return cleanConfig(JSON.parse(localStorage.getItem(CONFIG))); } catch { return emptyConfig(); }
}

export function saveConfig(config) {
  localStorage.setItem(CONFIG, JSON.stringify(config));
}

/** {items, title, fetched, error, needsProxy} for a feed, or null. */
export function loadItems(id) {
  try { return JSON.parse(localStorage.getItem(ITEMS + id)); } catch { return null; }
}

export function saveItems(id, entry) {
  try {
    localStorage.setItem(ITEMS + id, JSON.stringify(entry));
  } catch {
    // Storage full: the cache is disposable, the config isn't.
    clearItems();
  }
}

/** Removes cached items, except for the given feed ids. */
export function clearItems(keep = []) {
  const ids = new Set(keep);
  for (let i = localStorage.length - 1; i >= 0; i--) {
    const k = localStorage.key(i);
    if (k && k.startsWith(ITEMS) && !ids.has(k.slice(ITEMS.length))) localStorage.removeItem(k);
  }
}

/** Small device-only state: selected feed, last sync, proxy check result. */
export function meta() {
  try { return JSON.parse(localStorage.getItem(META)) || {}; } catch { return {}; }
}

export function setMeta(patch) {
  localStorage.setItem(META, JSON.stringify({ ...meta(), ...patch }));
}
