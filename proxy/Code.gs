/**
 * RSSignal proxy. Deploy it in your own Google account:
 * Deploy → New deployment → Web app → Execute as: Me → Who has access: Anyone.
 *
 * The browser can't read most feeds (including Google News) directly because
 * those sites don't allow cross-site requests. This script fetches them for you
 * and returns only headlines, links, sources and dates as JSON.
 * It runs in your account, costs nothing, logs nothing and only answers
 * requests that carry your secret key.
 */
var KEY = '__KEY__';
var VERSION = 1;
var MAX_URLS = 20;
var MAX_ITEMS = 50;
var MAX_BYTES = 2000000;
var MAX_TEXT = 300;
var TTL_OK = 900;
var TTL_ERROR = 120;

function doGet(e) {
  var p = (e && e.parameters) || {};
  var out;
  if (KEY === '__' + 'KEY__' || first(p.k) !== KEY) {
    out = { v: VERSION, error: 'Wrong or missing key' };
  } else {
    var n = Math.max(1, Math.min(MAX_ITEMS, parseInt(first(p.n), 10) || 20));
    out = { v: VERSION, feeds: fetchFeeds((p.u || []).slice(0, MAX_URLS), n) };
  }
  return ContentService.createTextOutput(JSON.stringify(out)).setMimeType(ContentService.MimeType.JSON);
}

function first(list) {
  return list && list.length ? String(list[0]) : '';
}

function fetchFeeds(urls, n) {
  var result = {};
  var cache = CacheService.getScriptCache();
  var keyOf = {};
  urls.forEach(function (u) { keyOf[u] = cacheKey(u, n); });
  var cached = cache.getAll(urls.map(function (u) { return keyOf[u]; }));
  var misses = [];
  urls.forEach(function (u) {
    var hit = cached[keyOf[u]];
    if (hit) result[u] = JSON.parse(hit);
    else if (!/^https?:\/\/[^\s"<>]+$/i.test(u)) result[u] = { error: 'Invalid web link' };
    else misses.push(u);
  });
  if (!misses.length) return result;

  var options = { muteHttpExceptions: true, followRedirects: true, headers: { 'User-Agent': 'Mozilla/5.0 (compatible; RSSignal)' } };
  var responses;
  try {
    responses = UrlFetchApp.fetchAll(misses.map(function (u) { return Object.assign({ url: u }, options); }));
  } catch (err) {
    // One unreachable host makes fetchAll throw for all of them; retry one by one.
    responses = misses.map(function (u) {
      try { return UrlFetchApp.fetch(u, options); } catch (e) { return e; }
    });
  }

  var toCache = {};
  var errors = {};
  misses.forEach(function (u, i) {
    var feed = toFeed(responses[i], n);
    result[u] = feed;
    var json = JSON.stringify(feed);
    if (json.length < 90000) (feed.error ? errors : toCache)[keyOf[u]] = json;
  });
  if (Object.keys(toCache).length) cache.putAll(toCache, TTL_OK);
  if (Object.keys(errors).length) cache.putAll(errors, TTL_ERROR);
  return result;
}

function cacheKey(url, n) {
  var digest = Utilities.computeDigest(Utilities.DigestAlgorithm.MD5, url, Utilities.Charset.UTF_8);
  return 'f' + VERSION + ':' + n + ':' + Utilities.base64Encode(digest);
}

function toFeed(response, n) {
  if (!response || typeof response.getResponseCode !== 'function') {
    return { error: 'Could not reach the site' };
  }
  var code = response.getResponseCode();
  if (code !== 200) return { error: 'Could not load this site (HTTP ' + code + ')' };
  if (response.getContent().length > MAX_BYTES) return { error: 'Feed is larger than 2 MB' };
  var feed = parseFeed(response.getContentText());
  if (!feed) return { error: 'Not a valid RSS or Atom feed' };
  feed.items = feed.items.slice(0, n);
  return feed;
}

/**
 * Parses RSS 2.0, RSS 1.0 and Atom into {title, items: [{t, l, s, d}]}:
 * title, link, source and date (ms since epoch, 0 if unknown), newest first.
 * Regex-based on purpose: it tolerates the broken XML many feeds serve.
 */
function parseFeed(xml) {
  var head = xml.slice(0, 2000);
  if (!/<(rss|feed|rdf:RDF)[\s>]/i.test(head)) return null;
  var blocks = xml.match(/<(item|entry)[\s>][\s\S]*?<\/\1>/gi) || [];
  var start = xml.search(/<(item|entry)[\s>]/i);
  var title = text(tag(start < 0 ? xml : xml.slice(0, start), 'title'));
  var items = blocks.map(function (b) {
    var source = text(tag(b, 'source'));
    var t = text(tag(b, 'title'));
    // Google News appends " - Source" to every headline.
    if (source && t.length > source.length + 3 && t.slice(-source.length - 3) === ' - ' + source) {
      t = t.slice(0, -source.length - 3);
    }
    var d = Date.parse(text(tag(b, 'pubDate') || tag(b, 'published') || tag(b, 'updated') || tag(b, 'dc:date')));
    return { t: cut(t), l: link(b), s: cut(source), d: isNaN(d) ? 0 : d };
  }).filter(function (it) { return it.t && /^https?:\/\//i.test(it.l); });
  items.sort(function (a, b) { return b.d - a.d; });
  return { title: cut(title), items: items };
}

function tag(xml, name) {
  var m = new RegExp('<' + name + '(?:\\s[^>]*)?>([\\s\\S]*?)</' + name + '>', 'i').exec(xml);
  return m ? m[1] : '';
}

function link(block) {
  var links = block.match(/<link\b[^>]*>/gi) || [];
  var best = '';
  for (var i = 0; i < links.length; i++) {
    var href = /\bhref\s*=\s*["']([^"']+)["']/i.exec(links[i]);
    if (!href) continue;
    var rel = /\brel\s*=\s*["']([^"']+)["']/i.exec(links[i]);
    if (!rel || rel[1] === 'alternate') return decode(href[1]).trim();
    if (!best) best = decode(href[1]).trim();
  }
  return text(tag(block, 'link')) || best || text(tag(block, 'guid'));
}

function text(s) {
  s = s.replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1');
  // Decode twice: some feeds escape HTML that itself contains entities.
  s = decode(s).replace(/<[^>]*>/g, ' ');
  return decode(s).replace(/\s+/g, ' ').trim();
}

function decode(s) {
  var named = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', ndash: '–', mdash: '—', hellip: '…', laquo: '«', raquo: '»', rsquo: '’', lsquo: '‘', rdquo: '”', ldquo: '“' };
  return s.replace(/&(#x[0-9a-f]+|#\d+|[a-z]+);/gi, function (m, e) {
    if (e[0] === '#') {
      var code = e[1] === 'x' || e[1] === 'X' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10);
      return code > 0 && code < 0x110000 ? String.fromCodePoint(code) : m;
    }
    var v = named[e.toLowerCase()];
    return v === undefined ? m : v;
  });
}

function cut(s) {
  return s.length > MAX_TEXT ? s.slice(0, MAX_TEXT - 1) + '…' : s;
}
