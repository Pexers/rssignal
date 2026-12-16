// Google Drive sync in the browser: Google Identity Services token + Drive REST v3.
// Only the hidden app folder is used (scope drive.appdata): the app can't see any other file.
import { cleanConfig } from '../core/rssignal.mjs';

const SCOPE = 'https://www.googleapis.com/auth/drive.appdata';
const FILE = 'rssignal.json';
const API = 'https://www.googleapis.com/drive/v3/files';
const UPLOAD = 'https://www.googleapis.com/upload/drive/v3/files';
const TOKEN = 'rssignal:drive-token';

let gisReady;
let fileId;

function loadGis() {
  gisReady ??= new Promise((resolve, reject) => {
    const s = document.createElement('script');
    s.src = 'https://accounts.google.com/gsi/client';
    s.onload = resolve;
    s.onerror = () => { gisReady = null; reject(new Error('Couldn’t load Google sign-in.')); };
    document.head.append(s);
  });
  return gisReady;
}

function savedToken() {
  try {
    const t = JSON.parse(localStorage.getItem(TOKEN));
    return t && t.expires > Date.now() + 60000 ? t.value : null;
  } catch { return null; }
}

export const hasToken = () => !!savedToken();

/**
 * Gets an access token. Must run from a click: Google opens a popup the first time,
 * and later only flashes it (prompt: '') while the user is still signed in.
 */
export async function connect(clientId, interactive = true) {
  await loadGis();
  return new Promise((resolve, reject) => {
    const client = google.accounts.oauth2.initTokenClient({
      client_id: clientId,
      scope: SCOPE,
      callback: (r) => {
        if (r.error || !google.accounts.oauth2.hasGrantedAllScopes(r, SCOPE)) {
          reject(new Error(r.error === 'access_denied' || !r.error ? 'Google Drive permission was not allowed.' : 'Google sign-in failed. Please try again.'));
          return;
        }
        localStorage.setItem(TOKEN, JSON.stringify({ value: r.access_token, expires: Date.now() + r.expires_in * 1000 }));
        resolve();
      },
      error_callback: (e) => reject(new Error(e.type === 'popup_closed' ? 'You closed the sign-in window.' : 'Google sign-in failed.')),
    });
    client.requestAccessToken({ prompt: interactive ? 'consent' : '' });
  });
}

export async function disconnect() {
  const token = savedToken();
  localStorage.removeItem(TOKEN);
  fileId = null;
  if (token) {
    await loadGis();
    google.accounts.oauth2.revoke(token, () => {});
  }
}

async function api(url, options = {}) {
  const token = savedToken();
  if (!token) throw Object.assign(new Error('Sign in to Google Drive again.'), { auth: true });
  let res;
  try {
    res = await fetch(url, { cache: 'no-store', ...options, headers: { Authorization: `Bearer ${token}`, ...options.headers } });
  } catch {
    throw new Error('Couldn’t reach Google Drive.');
  }
  if (res.status === 401) {
    localStorage.removeItem(TOKEN);
    throw Object.assign(new Error('Sign in to Google Drive again.'), { auth: true });
  }
  if (!res.ok) throw new Error('Couldn’t sync with Google Drive. Please try again.');
  return res;
}

/** Reads rssignal.json from the app folder. Returns null if it doesn't exist yet. */
export async function readRemote() {
  if (!fileId) {
    const q = new URLSearchParams({ spaces: 'appDataFolder', q: `name='${FILE}' and trashed=false`, fields: 'files(id)', orderBy: 'createdTime' });
    const { files } = await (await api(`${API}?${q}`)).json();
    if (!files.length) return null;
    fileId = files[0].id;
  }
  let raw;
  try {
    raw = await (await api(`${API}/${fileId}?alt=media`)).json();
  } catch (e) {
    if (e.auth) throw e;
    fileId = null;
    throw e instanceof SyntaxError ? new Error('Couldn’t read synced feeds from Google Drive.') : e;
  }
  return cleanConfig(raw);
}

export async function writeRemote(config) {
  const body = JSON.stringify(config);
  if (fileId) {
    await api(`${UPLOAD}/${fileId}?uploadType=media`, { method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body });
    return;
  }
  const form = new FormData();
  form.append('metadata', new Blob([JSON.stringify({ name: FILE, parents: ['appDataFolder'], mimeType: 'application/json' })], { type: 'application/json' }));
  form.append('file', new Blob([body], { type: 'application/json' }));
  const res = await api(`${UPLOAD}?uploadType=multipart&fields=id`, { method: 'POST', body: form });
  fileId = (await res.json()).id;
}
