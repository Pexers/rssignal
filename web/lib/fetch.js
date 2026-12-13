// Loads feeds in the browser: through the user's own Apps Script proxy when set up,
// otherwise directly (works only for sites that allow cross-site requests).
import { feedUrl } from '../core/rssignal.mjs';

/** Must match VERSION in proxy/Code.gs (checked by the tests). */
export const PROXY_VERSION = 1;
/** The error proxy/Code.gs returns for a wrong key (checked by the tests). */
export const PROXY_BAD_KEY = 'Wrong or missing key';
const PROXY_BATCH = 20;
const TIMEOUT = 20000;

/**
 * Fetches feeds. Returns {results: Map(feedId → {items, title, error?, needsProxy?}), proxyVersion?}.
 * Never throws: failures are reported per feed.
 */
export async function fetchFeeds(feeds, config) {
  const n = config.settings.maxItems;
  const results = new Map();
  if (config.proxy) {
    let proxyVersion;
    const urls = [...new Set(feeds.map(feedUrl))];
    const batches = [];
    for (let i = 0; i < urls.length; i += PROXY_BATCH) batches.push(urls.slice(i, i + PROXY_BATCH));
    const byUrl = {};
    await Promise.all(batches.map(async (batch) => {
      try {
        const res = await callProxy(config.proxy, batch, n);
        proxyVersion = res.v;
        for (const u of batch) byUrl[u] = res.error ? { error: res.error } : res.feeds[u] || { error: 'No answer from your proxy.' };
      } catch (e) {
        for (const u of batch) byUrl[u] = { error: e.message };
      }
    }));
    for (const f of feeds) results.set(f.id, toResult(byUrl[feedUrl(f)], n));
    return { results, proxyVersion };
  }
  await Promise.all(feeds.map(async (f) => results.set(f.id, await fetchDirect(feedUrl(f), n))));
  return { results };
}

/** One GET to the proxy. Plain GET without custom headers, so the browser sends no preflight. */
export async function callProxy(proxy, urls, n) {
  const q = new URLSearchParams({ k: proxy.key, n: String(n) });
  for (const u of urls) q.append('u', u);
  let res;
  try {
    res = await fetch(`${proxy.url}?${q}`, { signal: AbortSignal.timeout(TIMEOUT), credentials: 'omit' });
  } catch (e) {
    throw new Error(e.name === 'TimeoutError' ? 'Your proxy took too long to answer.' : 'Could not reach your proxy. Check the URL and make sure access is set to "Anyone".');
  }
  const text = await res.text();
  try {
    return JSON.parse(text);
  } catch {
    // Apps Script answers with an HTML page when the deployment is wrong (not public, deleted, …).
    throw new Error('Your proxy returned a web page instead of JSON. Redeploy it with access set to "Anyone".');
  }
}

function toResult(r, n) {
  if (!r) return { items: [], error: 'No answer.' };
  if (r.error) return { items: [], error: r.error };
  return { title: r.title || '', items: (r.items || []).slice(0, n) };
}

async function fetchDirect(url, n) {
  // Google News never allows cross-site requests; don't waste a round trip.
  if (new URL(url).hostname === 'news.google.com') return { items: [], needsProxy: true };
  let res;
  try {
    res = await fetch(url, { signal: AbortSignal.timeout(TIMEOUT), credentials: 'omit' });
  } catch (e) {
    // A TypeError here almost always means the site blocks cross-site requests (CORS).
    return e.name === 'TimeoutError' ? { items: [], error: 'The site took too long to answer.' } : { items: [], needsProxy: true };
  }
  if (!res.ok) return { items: [], error: `Could not load this site (HTTP ${res.status}).` };
  const feed = parseFeed(await res.text());
  return feed ? { title: feed.title, items: feed.items.slice(0, n) } : { items: [], error: 'Not a valid RSS or Atom feed.' };
}

/** Parses RSS/Atom with the browser's XML parser into the same shape as the proxy returns. */
export function parseFeed(xml) {
  const doc = new DOMParser().parseFromString(xml, 'text/xml');
  if (doc.querySelector('parsererror')) return null;
  const root = doc.documentElement.localName;
  if (root !== 'rss' && root !== 'feed' && root !== 'RDF') return null;
  const text = (el, name) => {
    const node = [...el.children].find((c) => c.localName === name || c.nodeName === name);
    if (!node) return '';
    const raw = node.textContent;
    // Titles may contain escaped HTML: keep only its text.
    return (/[<&]/.test(raw) ? new DOMParser().parseFromString(raw, 'text/html').body.textContent : raw).replace(/\s+/g, ' ').trim();
  };
  const link = (el) => {
    const links = [...el.children].filter((c) => c.localName === 'link');
    const alt = links.find((l) => l.getAttribute('href') && (!l.getAttribute('rel') || l.getAttribute('rel') === 'alternate'));
    return (alt || links.find((l) => l.getAttribute('href')))?.getAttribute('href') || text(el, 'link') || text(el, 'guid');
  };
  const nodes = [...doc.getElementsByTagName('*')].filter((e) => e.localName === 'item' || e.localName === 'entry');
  const items = nodes.map((el) => {
    const s = text(el, 'source');
    let t = text(el, 'title');
    if (s && t.endsWith(' - ' + s)) t = t.slice(0, -s.length - 3);
    const d = Date.parse(text(el, 'pubDate') || text(el, 'published') || text(el, 'updated') || text(el, 'dc:date'));
    return { t, l: link(el).trim(), s, d: isNaN(d) ? 0 : d };
  }).filter((it) => it.t && /^https?:\/\//i.test(it.l));
  items.sort((a, b) => b.d - a.d);
  const channel = doc.querySelector('channel') || doc.documentElement;
  return { title: text(channel, 'title'), items };
}
