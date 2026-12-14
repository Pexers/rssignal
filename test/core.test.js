import { readFileSync, readdirSync, existsSync } from 'node:fs';
import vm from 'node:vm';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import * as core from '../web/core/rssignal.mjs';
import { PROXY_VERSION, PROXY_BAD_KEY } from '../web/lib/fetch.js';
import { loadItems, saveItems, invalidateCache, clearItems } from '../web/lib/store.js';

const { feedUrl, feedFromLink, feedFromInput, cleanConfig, mergeConfigs, touch, visibleItems, hideSource, unhideSource } = core;

// The shared logic is tested in Kotlin (shared/src/jvmTest). These check that the compiled
// JavaScript the web app ships behaves the same, on the same fixtures.
const fixture = (name) => readFileSync(new URL(`../fixtures/${name}`, import.meta.url), 'utf8');
const proxySource = readFileSync(new URL('../proxy/Code.gs', import.meta.url), 'utf8');
const web = new URL('../web/', import.meta.url);

// app.js can't run in Node, so a renamed @JsExport in shared/ would only fail in the browser.
test('web app: every core import exists, and every offline file is in the site', () => {
  const scripts = readdirSync(web, { recursive: true }).filter((f) => /\.js$/.test(f) && !f.startsWith('core'));
  for (const file of scripts) {
    const src = readFileSync(new URL(file, web), 'utf8');
    for (const [, names] of src.matchAll(/import\s*{([^}]+)}\s*from\s*'[./]*core\/rssignal\.mjs'/g)) {
      for (const name of names.split(',').map((n) => n.trim()).filter(Boolean)) {
        assert.equal(typeof core[name.split(/\s+as\s+/)[0]], 'function', `${file} imports ${name}`);
      }
    }
  }
  const shell = JSON.parse(readFileSync(new URL('sw.js', web), 'utf8').match(/SHELL = (\[.*\]);/)[1].replaceAll("'", '"'));
  for (const file of shell) assert.ok(existsSync(new URL(file, web)), `sw.js caches missing ${file}`);
});

test('compiled core: fixtures, links, sync and filtering match JVM', () => {
  for (const { feed, url } of JSON.parse(fixture('topic-urls.json'))) assert.equal(feedUrl(feed), url);

  const raw = JSON.parse(fixture('config.json'));
  assert.deepEqual(cleanConfig(raw), raw);
  assert.throws(() => cleanConfig({ version: 5, feeds: [] }), /newer version/);

  const { id, ...topic } = feedFromLink('https://www.google.pt/search?q=futebol&tbm=nws&tbs=sbd:1,qdr:w&hl=pt-PT');
  assert.match(id, /^[a-z0-9]{8}$/);
  assert.deepEqual(topic, { name: 'Futebol', type: 'topic', query: 'futebol', lang: 'pt-PT', sort: 'date' });
  assert.equal(feedFromInput('hnrss.org/frontpage', false, 'en-US', 'date').url, 'https://hnrss.org/frontpage');

  const newer = touch(raw);
  assert.deepEqual(mergeConfigs(raw, newer, false), { config: newer, push: false });

  const items = [
    { t: 'Older', l: 'https://github.com/a', s: '', d: 2 },
    { t: 'Newest', l: 'https://www.example.com/b', s: '', d: 3 },
    { t: 'Hidden', l: 'https://news.google.com/c', s: 'Reuters', d: 4 },
  ];
  assert.deepEqual(visibleItems(raw, 'hackern3ws', items).map((i) => i.s), ['example.com']);
  assert.deepEqual(visibleItems(raw, 'c1im4te', items).map((i) => i.t), ['Newest', 'Older']);
  assert.deepEqual(visibleItems(raw, 'st0ckmkt', items).map((i) => i.t), ['Older', 'Newest']);
  const hidden = hideSource(raw, 'Example.com', 'c1im4te');
  assert.deepEqual(unhideSource(hidden, 'Example.com', 'c1im4te'), raw);
});

// Values from the vm realm have other prototypes; a JSON round trip makes them comparable.
const parse = (xml) => JSON.parse(JSON.stringify(loadProxy().parseFeed(xml)));

function loadProxy() {
  const context = { Date };
  vm.runInNewContext(proxySource, context);
  return context;
}

test('proxy parses Google News RSS: preserves feed order, source suffix removed, entities decoded', () => {
  const feed = parse(fixture('google-news.xml'));
  assert.equal(feed.title, '"climate change" - Google News');
  assert.deepEqual(feed.items.map((i) => i.t), [
    'Global temperatures hit new record',
    'Cities & coasts: "adapt now" says report',
    'Café growers face drier seasons – study',
  ]);
  assert.equal(feed.items[0].s, 'The Daily Planet');
  assert.equal(feed.items[0].l, 'https://news.google.com/rss/articles/CBMiAAA?oc=5');
  assert.equal(feed.items[1].d, Date.parse('2026-12-12T18:05:00Z'));
});

test('proxy parses Atom: preserves feed order, alternate links and updated/published dates', () => {
  const feed = parse(fixture('atom.xml'));
  assert.equal(feed.title, 'Example Blog');
  assert.deepEqual(feed.items.map((i) => [i.t, i.l]), [
    ['First & older post', 'https://example.com/first'],
    ['Newest post', 'https://example.com/newest'],
  ]);
  assert.equal(loadProxy().parseFeed('<html><body>Not a feed</body></html>'), null);
});

test('proxy rejects requests without the right key, and its version matches the app', () => {
  const ctx = loadProxy();
  assert.equal(ctx.VERSION, PROXY_VERSION);
  ctx.ContentService = { MimeType: { JSON: 'json' }, createTextOutput: (s) => ({ setMimeType: () => JSON.parse(s) }) };
  assert.deepEqual(ctx.doGet({ parameters: { k: ['__KEY__'], u: ['https://example.com/'] } }), { v: PROXY_VERSION, error: PROXY_BAD_KEY });
  vm.runInContext("KEY = 'abc'", vm.createContext(ctx));
  assert.deepEqual(ctx.doGet({ parameters: { k: ['wrong'] } }), { v: PROXY_VERSION, error: PROXY_BAD_KEY });
});

test('web store caches feed items in memory and refreshes on cache invalidation', () => {
  const backing = new Map();
  let reads = 0;
  globalThis.localStorage = {
    get length() { return backing.size; },
    key: (i) => [...backing.keys()][i] ?? null,
    getItem: (k) => { reads++; return backing.get(k) ?? null; },
    setItem: (k, v) => backing.set(k, String(v)),
    removeItem: (k) => backing.delete(k),
  };
  invalidateCache();
  saveItems('f1', { items: [{ t: 'Climate summit', l: 'https://example.com/1', s: 'Wire', d: 1 }], fetched: 10 });
  reads = 0;
  assert.equal(loadItems('f1').items[0].t, 'Climate summit');
  assert.equal(loadItems('f1').items[0].t, 'Climate summit');
  assert.equal(reads, 0, 'repeated loadItems should hit memory without reading localStorage');

  backing.set('rssignal:items:f1', JSON.stringify({ items: [{ t: 'Updated from another tab', l: 'https://example.com/2', s: 'Wire', d: 2 }], fetched: 20 }));
  invalidateCache('rssignal:items:f1');
  assert.equal(loadItems('f1').items[0].t, 'Updated from another tab');
  assert.equal(reads, 1);

  clearItems();
  assert.equal(loadItems('f1'), null);
});
