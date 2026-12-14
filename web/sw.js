// Offline support: serves the app shell from the cache and updates it in the background.
// Feeds are never cached here; the app keeps its own copy of the latest headlines.
const CACHE = 'rssignal-v4';
const SHELL = ['./', 'index.html', 'styles.css', 'app.js', 'config.js', 'core/rssignal.mjs', 'lib/store.js', 'lib/fetch.js', 'lib/drive.js', 'icon.svg', 'manifest.webmanifest'];

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys()
    .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
    .then(() => self.clients.claim()));
});

self.addEventListener('fetch', (e) => {
  const url = new URL(e.request.url);
  if (e.request.method !== 'GET' || url.origin !== location.origin) return;
  // Stale-while-revalidate: instant start, and the next visit gets the new version.
  e.respondWith(caches.open(CACHE).then(async (cache) => {
    const cached = await cache.match(e.request, { ignoreSearch: true });
    const network = fetch(e.request).then((res) => {
      if (res.ok) cache.put(e.request, res.clone());
      return res;
    }).catch(() => cached);
    return cached || network;
  }));
});
