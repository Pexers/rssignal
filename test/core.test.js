import { readFileSync, readdirSync, existsSync } from 'node:fs';
import vm from 'node:vm';
import { test } from 'node:test';
import assert from 'node:assert/strict';
import * as core from '../web/core/rssignal.mjs';
import { PROXY_VERSION, PROXY_BAD_KEY } from '../web/lib/fetch.js';

const { feedUrl, feedFromLink, cleanConfig, cleanFeed, mergeConfigs, touch, proxyKey } = core;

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

test('compiled core: feed URLs match the shared fixtures', () => {
  for (const { feed, url } of JSON.parse(fixture('topic-urls.json'))) assert.equal(feedUrl(feed), url);
});

test('compiled core: config round trip, pasted links and sync', () => {
  const raw = JSON.parse(fixture('config.json'));
  assert.deepEqual(cleanConfig(raw), raw);
  assert.throws(() => cleanConfig({ version: 2, feeds: [] }), /newer version/);

  const { id, ...topic } = feedFromLink('https://www.google.pt/search?q=futebol&tbm=nws&tbs=sbd:1,qdr:w&hl=pt-PT');
  assert.match(id, /^[a-z0-9]{8}$/);
  assert.deepEqual(topic, { name: 'Futebol', type: 'topic', query: 'futebol', region: 'pt-PT', when: '7d' });
  assert.equal(feedFromLink('climate change'), null);
  assert.equal(cleanFeed({ type: 'url', url: 'javascript:alert(1)' }), null);

  const newer = touch(raw);
  assert.ok(Date.parse(newer.updated) > Date.parse(raw.updated));
  assert.deepEqual(mergeConfigs(raw, newer, false), { config: newer, push: false });
  assert.deepEqual(mergeConfigs(newer, null, false), { config: newer, push: true });
  assert.match(proxyKey(), /^[A-Za-z0-9]{32}$/);
});

// Values from the vm realm have other prototypes; a JSON round trip makes them comparable.
const parse = (xml) => JSON.parse(JSON.stringify(loadProxy().parseFeed(xml)));

function loadProxy() {
  const context = { Date };
  vm.runInNewContext(proxySource, context);
  return context;
}

test('proxy parses Google News RSS: newest first, source suffix removed, entities decoded', () => {
  const feed = parse(fixture('google-news.xml'));
  assert.equal(feed.title, '"climate change" - Google News');
  assert.deepEqual(feed.items.map((i) => i.t), [
    'Cities & coasts: "adapt now" says report',
    'Global temperatures hit new record',
    'Café growers face drier seasons – study',
  ]);
  assert.equal(feed.items[1].s, 'The Daily Planet');
  assert.equal(feed.items[1].l, 'https://news.google.com/rss/articles/CBMiAAA?oc=5');
  assert.equal(feed.items[0].d, Date.parse('2026-12-12T18:05:00Z'));
});

test('proxy parses Atom: alternate links and updated/published dates', () => {
  const feed = parse(fixture('atom.xml'));
  assert.equal(feed.title, 'Example Blog');
  assert.deepEqual(feed.items.map((i) => [i.t, i.l]), [
    ['Newest post', 'https://example.com/newest'],
    ['First & older post', 'https://example.com/first'],
  ]);
  assert.equal(loadProxy().parseFeed('<html><body>Not a feed</body></html>'), null);
});

test('proxy rejects requests without the right key, and its version matches the app', () => {
  const ctx = loadProxy();
  assert.equal(ctx.VERSION, PROXY_VERSION);
  ctx.ContentService = { MimeType: { JSON: 'json' }, createTextOutput: (s) => ({ setMimeType: () => JSON.parse(s) }) };
  assert.deepEqual(ctx.doGet({ parameters: { k: ['__KEY__'], u: ['https://example.com/'] } }), { v: 1, error: PROXY_BAD_KEY });
  vm.runInContext("KEY = 'abc'", vm.createContext(ctx));
  assert.deepEqual(ctx.doGet({ parameters: { k: ['wrong'] } }), { v: 1, error: PROXY_BAD_KEY });
});
