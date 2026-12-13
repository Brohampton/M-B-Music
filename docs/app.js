/* Drive Music — web app (iPhone, Android or any phone browser).
 * Syncs songs from a Google Drive folder into this phone's storage, then plays them offline.
 * Uses one <audio> element + the Media Session API, so playback continues with the screen locked and
 * lock-screen / AirPods / earbud controls (play, pause, next, previous) work.
 */
"use strict";

const $ = (id) => document.getElementById(id);
// What kind of phone this is, for wording and for the name friends see ("Billy · iPhone").
const DEVICE = /iPhone|iPad|iPod/.test(navigator.userAgent) ? "iPhone"
  : /SamsungBrowser|SM-[A-Z0-9]+/.test(navigator.userAgent) ? "Samsung"
  : /Android/.test(navigator.userAgent) ? "Android" : "Web";
const ON_PHONE = DEVICE === "Web" ? "this device" : `this ${DEVICE === "Android" ? "phone" : DEVICE}`;
const CFG = window.DRIVE_MUSIC_CONFIG || {};
const SCOPE = "https://www.googleapis.com/auth/drive"; // reads the music folder; writes only the shared-playlist files
const FILES = "https://www.googleapis.com/drive/v3/files";
const FOLDER = "application/vnd.google-apps.folder";
const AUDIO_EXT = {
  mp3: "audio/mpeg", mp2: "audio/mpeg", mp1: "audio/mpeg", mpga: "audio/mpeg",
  m4a: "audio/mp4", m4b: "audio/mp4", m4p: "audio/mp4", mp4: "audio/mp4", alac: "audio/mp4", aac: "audio/aac",
  flac: "audio/flac", wav: "audio/wav", aif: "audio/aiff", aiff: "audio/aiff", aifc: "audio/aiff", caf: "audio/x-caf",
  ogg: "audio/ogg", oga: "audio/ogg", opus: "audio/ogg", spx: "audio/ogg", webm: "audio/webm", weba: "audio/webm",
  wma: "audio/x-ms-wma", amr: "audio/amr", "3gp": "audio/3gpp", "3ga": "audio/3gpp", ac3: "audio/ac3", mka: "audio/x-matroska",
  ape: "audio/x-ape", wv: "audio/x-wavpack", mid: "audio/midi", midi: "audio/midi",
};

// ------------------------------------------------------------ small helpers

const store = {
  get(k, d = null) { try { const v = localStorage.getItem("dm_" + k); return v == null ? d : JSON.parse(v); } catch { return d; } },
  set(k, v) { try { localStorage.setItem("dm_" + k, JSON.stringify(v)); } catch {} },
  del(k) { try { localStorage.removeItem("dm_" + k); } catch {} },
};
const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const ext = (name) => (name.includes(".") ? name.split(".").pop().toLowerCase() : "");
const icon = (id) => `<svg><use href="#i-${id}"/></svg>`;
function fmt(sec) {
  if (!isFinite(sec) || sec < 0) sec = 0;
  sec = Math.floor(sec);
  const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
  return h ? `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}` : `${m}:${String(s).padStart(2, "0")}`;
}
function toast(msg) {
  const t = $("toast"); t.textContent = msg; t.classList.add("show");
  clearTimeout(toast._t); toast._t = setTimeout(() => t.classList.remove("show"), 2600);
}
function log(msg) {
  const lines = store.get("log", []);
  const stamp = new Date().toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });
  lines.push(`${stamp}  ${msg}`);
  store.set("log", lines.slice(-60));
  renderSyncPanel();
}

// ------------------------------------------------------------ database (IndexedDB)

const DB = (() => {
  let dbp;
  const open = () => dbp || (dbp = new Promise((res, rej) => {
    const r = indexedDB.open("drivemusic", 1);
    r.onupgradeneeded = () => {
      const d = r.result;
      d.createObjectStore("songs", { keyPath: "id" }); // song info (small)
      d.createObjectStore("audio");                     // song files (ArrayBuffer)
      d.createObjectStore("art");                       // album art (ArrayBuffer, jpeg)
    };
    r.onsuccess = () => res(r.result);
    r.onerror = () => rej(r.error);
  }));
  async function run(name, mode, fn) {
    const d = await open();
    return new Promise((res, rej) => {
      const t = d.transaction(name, mode);
      const req = fn(t.objectStore(name));
      let out;
      if (req) req.onsuccess = () => { out = req.result; };
      t.oncomplete = () => res(out);
      t.onerror = () => rej(t.error);
      t.onabort = () => rej(t.error || new Error("Storage write aborted (phone may be out of space)"));
    });
  }
  return {
    songs: () => run("songs", "readonly", (s) => s.getAll()),
    putSong: (v) => run("songs", "readwrite", (s) => s.put(v)),
    delSong: (id) => run("songs", "readwrite", (s) => s.delete(id)),
    audio: (id) => run("audio", "readonly", (s) => s.get(id)),
    putAudio: (id, buf) => run("audio", "readwrite", (s) => s.put(buf, id)),
    delAudio: (id) => run("audio", "readwrite", (s) => s.delete(id)),
    art: (id) => run("art", "readonly", (s) => s.get(id)),
    putArt: (id, buf) => run("art", "readwrite", (s) => s.put(buf, id)),
    delArt: (id) => run("art", "readwrite", (s) => s.delete(id)),
  };
})();

// ------------------------------------------------------------ Google sign-in (redirect flow; works in home-screen apps)

const Auth = {
  redirectUri() { return location.origin + location.pathname.replace(/index\.html$/, ""); },
  token() {
    const t = store.get("token");
    return t && t.exp > Date.now() ? t.value : null;
  },
  /** Minutes left on the current sign-in (web sign-ins last about an hour). */
  minutesLeft() { const t = store.get("token"); return t ? (t.exp - Date.now()) / 60000 : 0; },
  signIn(after, silent = false) {
    if (!CFG.clientId || CFG.clientId.startsWith("PASTE")) {
      alertBox("Setup needed", "The Google Client ID hasn't been added to config.js yet. See the README (web app section).");
      return;
    }
    const state = Math.random().toString(36).slice(2);
    store.set("oauth_state", state);
    store.set("after_signin", after || null);
    store.set("silent_attempt", silent);
    const p = new URLSearchParams({
      client_id: CFG.clientId, redirect_uri: this.redirectUri(), response_type: "token",
      scope: SCOPE, include_granted_scopes: "true", state,
    });
    const me = store.get("me");
    if (me?.email) p.set("login_hint", me.email);
    if (silent) p.set("prompt", "none"); // bounce through Google with no screens if it already knows you
    location.href = "https://accounts.google.com/o/oauth2/v2/auth?" + p.toString();
  },
  /**
   * Quietly renew the sign-in (takes about a second, no taps) and come back to [after].
   * Never while music is playing (the page reloads), and at most once every 2 minutes so it can't loop.
   */
  silentRenew(after) {
    if (!store.get("signedIn") || store.get("silentBlocked")) return false;
    if (!audio.paused) { store.set("renewWhenPaused", after); return false; }
    if (Date.now() - store.get("silentAt", 0) < 120000) return false;
    store.set("silentAt", Date.now());
    this.signIn(after, true);
    return true;
  },
  /** Called on page load: picks up the token Google sends back in the address. */
  handleRedirect() {
    if (!location.hash.includes("access_token") && !location.hash.includes("error=")) return null;
    const p = new URLSearchParams(location.hash.slice(1));
    history.replaceState(null, "", this.redirectUri());
    const wasSilent = store.get("silent_attempt");
    store.del("silent_attempt");
    if (p.get("error")) {
      if (wasSilent) {
        // Google wants a tap (e.g. first time on this phone). Stop trying quietly until they sign in by hand.
        store.set("silentBlocked", true);
        log("Google needs you to sign in again — tap ⟳ → Sync now.");
      } else log("Sign-in failed: " + p.get("error"));
      store.del("after_signin");
      return null;
    }
    if (p.get("state") !== store.get("oauth_state")) { log("Sign-in ignored (state mismatch)"); return null; }
    store.set("token", { value: p.get("access_token"), exp: Date.now() + (Number(p.get("expires_in") || 3600) - 120) * 1000 });
    store.set("signedIn", true);
    store.del("silentBlocked");
    if (!wasSilent) log("Signed in to Google Drive");
    const after = store.get("after_signin");
    store.del("after_signin");
    return after;
  },
  signOut() { store.del("token"); store.set("signedIn", false); },
};

class AuthError extends Error {}

async function drive(url, asBuffer = false) {
  const tok = Auth.token();
  if (!tok) throw new AuthError("Signed out");
  const res = await fetch(url, { headers: { Authorization: "Bearer " + tok } });
  if (res.status === 401) { store.del("token"); throw new AuthError("Sign-in expired"); }
  if (!res.ok) throw new Error(`Google Drive error ${res.status}: ${(await res.text()).slice(0, 200)}`);
  return asBuffer ? res : res.json();
}

async function listQuery(q) {
  const out = [];
  let pageToken = null;
  do {
    const p = new URLSearchParams({
      q, fields: "nextPageToken,files(id,name,mimeType,md5Checksum,size,shortcutDetails(targetId,targetMimeType))", orderBy: "folder,name",
      pageSize: "1000", supportsAllDrives: "true", includeItemsFromAllDrives: "true",
    });
    if (pageToken) p.set("pageToken", pageToken);
    const j = await drive(`${FILES}?${p}`);
    out.push(...(j.files || []));
    pageToken = j.nextPageToken || null;
  } while (pageToken);
  return out;
}
const listChildren = (id, foldersOnly) =>
  listQuery(`'${id}' in parents and trashed=false` + (foldersOnly ? ` and mimeType='${FOLDER}'` : ""));
const listShared = () => listQuery(`sharedWithMe=true and mimeType='${FOLDER}' and trashed=false`);
const cleanName = (n) => n.replace(/[\\/:*?"<>|]/g, "_").trim() || "_";

async function listSongsRecursive(rootId) {
  const songs = [], queue = [[rootId, ""]], seen = new Set([rootId]), songIds = new Set();
  while (queue.length) {
    const [id, rel] = queue.shift();
    for (const raw of await listChildren(id, false)) {
      // Follow Drive shortcuts to the real song/folder they point to.
      const f = raw.mimeType === "application/vnd.google-apps.shortcut" && raw.shortcutDetails?.targetId
        ? { ...raw, id: raw.shortcutDetails.targetId, mimeType: raw.shortcutDetails.targetMimeType || "", md5Checksum: undefined, size: undefined }
        : raw;
      if (f.mimeType === FOLDER) {
        if (!seen.has(f.id)) { seen.add(f.id); queue.push([f.id, rel + cleanName(f.name) + "/"]); }
      } else if (((f.mimeType || "").startsWith("audio/") || AUDIO_EXT[ext(f.name)]) && !songIds.has(f.id)) {
        songIds.add(f.id);
        songs.push({ ...f, relDir: rel });
      }
    }
  }
  return songs;
}

// ------------------------------------------------------------ reading song tags + art

function readTags(blob) {
  return new Promise((resolve) => {
    if (!window.jsmediatags) return resolve({});
    const timer = setTimeout(() => resolve({}), 8000);
    window.jsmediatags.read(blob, {
      onSuccess: (r) => { clearTimeout(timer); resolve(r.tags || {}); },
      onError: () => { clearTimeout(timer); resolve({}); },
    });
  });
}

async function shrinkArt(picture) {
  try {
    const raw = new Blob([new Uint8Array(picture.data)], { type: picture.format || "image/jpeg" });
    if (!window.createImageBitmap) return await raw.arrayBuffer();
    const bmp = await createImageBitmap(raw);
    const size = 320, c = document.createElement("canvas");
    c.width = c.height = size;
    const s = Math.min(bmp.width, bmp.height);
    c.getContext("2d").drawImage(bmp, (bmp.width - s) / 2, (bmp.height - s) / 2, s, s, 0, 0, size, size);
    const out = await new Promise((r) => c.toBlob(r, "image/jpeg", 0.85));
    return out ? await out.arrayBuffer() : await raw.arrayBuffer();
  } catch { return null; }
}

// ------------------------------------------------------------ artists (detected automatically)

const FEAT = /\s*[(\[]?\s*\b(?:feat\.?|ft\.?|featuring)\s+|\s*[(\[]\s*with\s+/i;
const TITLE_FEAT = /[(\[]\s*(?:feat\.?|ft\.?|featuring|with)\s+([^)\]]+)[)\]]/gi;
function splitList(str) {
  const out = [], hasComma = str.includes(",");
  for (const chunk of str.split(/[;/]/)) {
    const bits = chunk.split(",");
    for (let i = 0; i < bits.length; i++) {
      let b = bits[i];
      if (i + 1 < bits.length && /^\s*the\s/i.test(bits[i + 1])) { b += "," + bits[i + 1]; i++; } // "Tyler, The Creator"
      if (hasComma && b.includes(" & ")) out.push(...b.split(" & ")); else out.push(b);
    }
  }
  return out.map((x) => x.trim()).filter(Boolean);
}
/** "Pop Smoke feat. Lil Tjay" → ["Pop Smoke", "Lil Tjay"]; also reads "(feat. X)" in titles. */
function splitArtists(tag, title) {
  const out = [];
  if (tag && tag !== "Unknown artist") for (const piece of tag.split(new RegExp(FEAT.source, "gi"))) out.push(...splitList(piece.trim().replace(/[)\]]+$/, "").trim()));
  for (const m of (title || "").matchAll(TITLE_FEAT)) out.push(...splitList(m[1]));
  const seen = new Set();
  return out.filter((a) => { const k = a.toLowerCase(); if (seen.has(k)) return false; seen.add(k); return true; });
}
/** "Pop Smoke - Dior.mp3" → {artist, title} when a file has no artist info. */
function fromFileName(name) {
  const base = name.replace(/\.[^.]+$/, "");
  const i = base.indexOf(" - ");
  if (i <= 0 || i >= base.length - 3) return null;
  const artist = base.slice(0, i).replace(/^[\d.\s]+/, "").trim(), title = base.slice(i + 3).trim();
  return artist && title ? { artist, title } : null;
}
function artistGroups(list) {
  const m = new Map();
  for (const s of list) for (const a of s.artists) {
    const k = a.toLowerCase();
    if (!m.has(k)) m.set(k, { name: a, items: [] });
    m.get(k).items.push(s);
  }
  return [...m.values()].sort((a, b) => a.name.localeCompare(b.name, undefined, { sensitivity: "base" }));
}

// ------------------------------------------------------------ automatic sorting: language, genre, love songs
// Same rules as the Samsung app (SmartSort.kt), so both apps group songs the same way.

const Smart = (() => {
  const LOVE = "❤️ Love songs";
  const count = (re, t) => (t.match(re) || []).length;
  function detect(t) {
    if (!t || !t.trim()) return null;
    if (/[əƏ]/.test(t)) return "Azerbaijani";
    if (/[Ѐ-ӿ]/.test(t)) return /[іїєґІЇЄҐ]/.test(t) ? "Ukrainian" : "Russian";
    if (/[֐-׿]/.test(t)) return "Hebrew";
    if (/[پچژگ]/.test(t)) return "Persian";
    if (/[؀-ۿ]/.test(t)) return "Arabic";
    if (/[԰-֏]/.test(t)) return "Armenian";
    if (/[Ⴀ-ჿ]/.test(t)) return "Georgian";
    if (/[Ͱ-Ͽ]/.test(t)) return "Greek";
    if (/[ऀ-ॿ]/.test(t)) return "Hindi";
    if (/[가-힯]/.test(t)) return "Korean";
    if (/[぀-ヿ]/.test(t)) return "Japanese";
    if (/[一-鿿]/.test(t)) return "Chinese";
    if (/[฀-๿]/.test(t)) return "Thai";
    if (/[ğışĞİŞ]/.test(t)) return "Turkish";
    if (/[ñ¿¡]/.test(t) || count(/\b(el|la|los|las|mi|tu|que|amor|corazón|quiero|noche|vida|con|para|por)\b/gi, t) >= 2) return "Spanish";
    if (/[ãõ]/.test(t)) return "Portuguese";
    if (/[œæàâçèêëîïôûù]/i.test(t) || count(/\b(je|tu|le|les|des|une|mon|ma|toi|moi|pas|c'est|j'ai)\b/gi, t) >= 2) return "French";
    if (/[äöüß]/i.test(t)) return "German";
    if (/[a-z]/i.test(t)) return "English";
    return null;
  }
  function language(title, artist, album) {
    const t = detect(title), a = detect(artist);
    if (t && t !== "English") return t;
    if (a && a !== "English") return a;
    return t || detect(album) || a || "Other";
  }
  function normalizeGenre(raw) {
    const g = (raw || "").trim().toLowerCase();
    if (!g || ["unknown genre", "other", "unknown", "music"].includes(g)) return null;
    const rules = [
      [/rap|hip.?hop|trap|drill|grime/, "Hip-Hop & Rap"], [/r&b|rnb|r'n'b|soul|funk/, "R&B & Soul"],
      [/reggaeton|latin|salsa|bachata|urbano|cumbia/, "Latin"], [/reggae|dancehall|afro/, "Reggae & Afrobeats"],
      [/dance|electro|house|edm|techno|trance|dubstep/, "Dance & Electronic"], [/rock|metal|punk|alternative|indie|grunge/, "Rock & Alternative"],
      [/chanson|шансон/, "Chanson"], [/pop|k-pop|j-pop/, "Pop"], [/country/, "Country"], [/jazz|blues/, "Jazz & Blues"],
      [/classical|opera|orchestra/, "Classical"], [/gospel|christian|worship/, "Gospel & Christian"],
      [/soundtrack|score|anime/, "Soundtracks"], [/folk|world|traditional/, "Folk & World"],
    ];
    for (const [re, name] of rules) if (re.test(g)) return name;
    const t = raw.trim();
    return t[0].toUpperCase() + t.slice(1);
  }
  const LOVE_WORDS = /\b(love|lovin|lover|loving|heart|baby|darling|kiss|romance|valentine|forever|my girl|sweetheart|amor|te amo|te quiero|corazón|mi vida|je t'aime|amour|mon cœur|ti amo|sevgi|sevgilim|sevirəm|eşq)\b|любов|люблю|любим|сердц|поцелу|нежн|милая|милый|родная|кохаю/i;
  const RAP_HINTS = /\b(lil|young|yung|mc|21|nba|kodak|gunna)\b|\$/i;

  const cache = () => store.get("artistGenres", {});
  function genreFor(tag, artists) {
    const fromTag = normalizeGenre(tag);
    if (fromTag) return fromTag;
    const c = cache();
    for (const a of artists) { const g = normalizeGenre(c[a.toLowerCase()]); if (g) return g; }
    if (artists.some((a) => RAP_HINTS.test(a))) return "Hip-Hop & Rap";
    return "Other";
  }

  /** Ask Apple's free public music catalog for an artist's genre (JSONP works without any special access). */
  function lookup(artist, country) {
    return new Promise((resolve) => {
      const cb = "itg_" + Math.random().toString(36).slice(2);
      const s = document.createElement("script");
      const done = (v) => { clearTimeout(timer); delete window[cb]; s.remove(); resolve(v); };
      const timer = setTimeout(() => done(null), 9000);
      window[cb] = (d) => {
        const want = artist.toLowerCase();
        const hit = (d?.results || []).find((r) => { const n = (r.artistName || "").toLowerCase(); return n === want || n.startsWith(want) || want.startsWith(n); });
        done(hit ? hit.primaryGenreName || "" : "");
      };
      s.onerror = () => done(null);
      s.src = `https://itunes.apple.com/search?term=${encodeURIComponent(artist)}&entity=musicArtist&limit=3&country=${country}&callback=${cb}`;
      document.head.appendChild(s);
    });
  }

  let learning = false;
  /** Look up artists we don't know yet (one every ~3 s, max 60 per run), then re-sort. Each artist only once. */
  async function learn() {
    if (learning || !navigator.onLine) return;
    const c = cache();
    const todo = [...new Set(songs.flatMap((s) => s.artists))]
      .filter((a) => a && a !== "Unknown artist" && !(a.toLowerCase() in c)).slice(0, 60);
    if (!todo.length) return;
    learning = true;
    let learned = false;
    try {
      for (const a of todo) {
        const cyr = /[Ѐ-ӿ]/.test(a);
        let g = await lookup(a, cyr ? "ru" : "us");
        if (g === "" && cyr) g = await lookup(a, "us");
        if (g === null) break; // offline or blocked: try again another time
        const cc = cache(); cc[a.toLowerCase()] = g; store.set("artistGenres", cc);
        if (g) learned = true;
        await sleep(3000);
      }
    } finally {
      learning = false;
      if (learned) {
        for (const s of songs) s.autoGenre = genreFor(s.genre, s.artists);
        if (tab === T_GENRES || tab === T_SONGS) render();
      }
    }
  }

  return { LOVE, language, genreFor, isLove: (t) => LOVE_WORDS.test(t || ""), learn };
})();

// ------------------------------------------------------------ library state

let songs = [];             // all song records (without audio data)
let byId = new Map();
const artUrls = new Map();  // song id -> object URL for its art

async function loadLibrary() {
  const all = await DB.songs();
  // Drive songs only. Anything imported from the phone earlier is removed to keep the library clean.
  const outside = all.filter((s) => s.local);
  if (outside.length) {
    for (const s of outside) { await DB.delAudio(s.id).catch(() => {}); await DB.delArt(s.id).catch(() => {}); await DB.delSong(s.id).catch(() => {}); }
    log(`Removed ${plural(outside.length)} that weren't from the Drive folder (this app only plays Drive songs).`);
  }
  songs = all.filter((s) => !s.excluded && !s.local);
  for (const s of songs) {
    if (s.artist === "Unknown artist") {
      const f = fromFileName(s.name);
      if (f) { s.artist = f.artist; if (s.title === s.name.replace(/\.[^.]+$/, "")) s.title = f.title; }
    }
    s.artists = splitArtists(s.artist, s.title);
    if (!s.artists.length) s.artists = [s.artist];
    s.language = Smart.language(s.title, s.artist, s.album);
    s.autoGenre = Smart.genreFor(s.genre, s.artists);
    s.love = Smart.isLove(s.title);
  }
  songs.sort((a, b) => a.title.localeCompare(b.title, undefined, { sensitivity: "base" }));
  byId = new Map(songs.map((s) => [s.id, s]));
  render();
  Smart.learn(); // look up genres for new artists in the background
}

async function artUrl(id) {
  if (artUrls.has(id)) return artUrls.get(id);
  const song = byId.get(id);
  if (!song || !song.hasArt) { artUrls.set(id, null); return null; }
  const buf = await DB.art(id).catch(() => null);
  const url = buf ? URL.createObjectURL(new Blob([buf], { type: "image/jpeg" })) : null;
  artUrls.set(id, url);
  return url;
}

// Load art only for rows that scroll into view (keeps memory low with big libraries).
const artObserver = new IntersectionObserver((entries) => {
  for (const e of entries) {
    if (!e.isIntersecting) continue;
    const el = e.target;
    artObserver.unobserve(el);
    artUrl(el.dataset.art).then((u) => { if (u) { el.style.backgroundImage = `url("${u}")`; el.innerHTML = ""; el.classList.add("loaded"); } });
  }
}, { root: null, rootMargin: "300px" });

// ------------------------------------------------------------ main screen

const TABS = ["Songs", "Playlists", "Tags", "Artists", "Albums", "Genres", "Languages", "Folders"];
const T_SONGS = 0, T_PLAYLISTS = 1, T_TAGS = 2, T_ARTISTS = 3, T_ALBUMS = 4, T_GENRES = 5, T_LANGUAGES = 6, T_FOLDERS = 7;
let openPlaylist = null; // playlist id
let openTag = null;      // tag id
let tab = store.get("tab", 0); if (tab > 7) tab = 0;
let openGroup = null;
let query = "";
let songSort = store.get("songSort", "title"), songTagFilter = null;
let plSort = "custom", plTagFilter = null, plEditing = false, plListEditing = false, tagSort = "title";
const SORTS = { custom: "Custom order", title: "Title A–Z", artist: "Artist", album: "Album", genre: "Genre", language: "Language", recent: "Recently added" };
const plural = (n, w = "song") => `${n} ${w}${n === 1 ? "" : "s"}`;

function sortSongs(list, mode) {
  const by = (f) => list.slice().sort((a, b) => f(a).localeCompare(f(b), undefined, { sensitivity: "base" }));
  if (mode === "title") return by((s) => s.title);
  if (mode === "artist") return by((s) => s.artist + "\u0000" + s.album + "\u0000" + s.title);
  if (mode === "album") return by((s) => s.album + "\u0000" + s.title);
  if (mode === "genre") return by((s) => (s.autoGenre === "Other" ? "\uffff" : s.autoGenre) + "\u0000" + s.artist + "\u0000" + s.title);
  if (mode === "language") return by((s) => (s.language === "Other" ? "\uffff" : s.language) + "\u0000" + s.artist + "\u0000" + s.title);
  if (mode === "recent") return list.slice().sort((a, b) => (b.addedAt || 0) - (a.addedAt || 0));
  return list;
}

function filtered() {
  const q = query.trim().toLowerCase();
  if (!q) return songs;
  return songs.filter((s) => (s.title + " " + s.artist + " " + s.album + " " + s.relDir).toLowerCase().includes(q));
}

function groups(list) {
  if (tab === T_ARTISTS) {
    return artistGroups(list).map((g) => ({ key: g.name, title: g.name, sub: plural(g.items.length), items: g.items }));
  }
  const bucket = (fn) => { const m = new Map(); for (const s of list) { const k = fn(s); if (!m.has(k)) m.set(k, []); m.get(k).push(s); } return m; };
  if (tab === T_GENRES) {
    const love = list.filter((s) => s.love);
    const gs = [...bucket((s) => s.autoGenre).entries()].map(([k, items]) => ({ key: "g:" + k, title: k, sub: plural(items.length), items }))
      .sort((a, b) => (a.title === "Other") - (b.title === "Other") || a.title.localeCompare(b.title));
    return (love.length ? [{ key: "g:love", title: Smart.LOVE, sub: plural(love.length), items: love }] : []).concat(gs);
  }
  if (tab === T_LANGUAGES) {
    return [...bucket((s) => s.language).entries()].map(([k, items]) => ({ key: "l:" + k, title: k, sub: plural(items.length), items }))
      .sort((a, b) => (a.title === "Other") - (b.title === "Other") || b.items.length - a.items.length);
  }
  const key = { [T_ALBUMS]: (s) => s.album + "\u0000" + s.artist, [T_FOLDERS]: (s) => s.relDir || "(top folder)" }[tab];
  const m = new Map();
  for (const s of list) { const k = key(s); if (!m.has(k)) m.set(k, []); m.get(k).push(s); }
  return [...m.entries()].map(([k, items]) => {
    const n = plural(items.length);
    if (tab === T_ALBUMS) return { key: k, title: items[0].album, sub: `${items[0].artist} · ${n}`, items };
    if (tab === T_FOLDERS) return { key: k, title: k === "(top folder)" ? "Top of your Drive folder" : k.replace(/\/$/, "").split("/").pop(), sub: `${k === "(top folder)" ? "Music Sync" : k.replace(/\/$/, "")} · ${n}`, items };
    return { key: k, title: k, sub: n, items };
  }).sort((a, b) => a.title.localeCompare(b.title, undefined, { sensitivity: "base" }));
}

// ---- tags (labels you create, e.g. "Rock") ----

const Tags = {
  all() { return store.get("tags", []); },
  map() { return store.get("songTags", {}); },
  save(tags, map) { if (tags) store.set("tags", tags); if (map) store.set("songTags", map); },
  get(id) { return this.all().find((t) => t.id === id) || null; },
  of(songId) { return new Set(this.map()[songId] || []); },
  songs(tagId, list = songs) { const m = this.map(); return list.filter((s) => (m[s.id] || []).includes(tagId)); },
  create(name) {
    name = name.trim() || "Tag";
    const ex = this.all().find((t) => t.name.toLowerCase() === name.toLowerCase());
    if (ex) return ex;
    const t = { id: "t" + Date.now().toString(36) + Math.random().toString(36).slice(2, 6), name };
    this.save([...this.all(), t]); return t;
  },
  rename(id, name) { this.save(this.all().map((t) => (t.id === id ? { ...t, name: name.trim() || t.name } : t))); },
  delete(id) {
    const m = this.map();
    for (const k of Object.keys(m)) { m[k] = m[k].filter((x) => x !== id); if (!m[k].length) delete m[k]; }
    this.save(this.all().filter((t) => t.id !== id), m);
  },
  toggle(songId, tagId) {
    const m = this.map(), cur = new Set(m[songId] || []);
    cur.has(tagId) ? cur.delete(tagId) : cur.add(tagId);
    if (cur.size) m[songId] = [...cur]; else delete m[songId];
    this.save(null, m);
  },
  addTo(tagId, ids) { const m = this.map(); for (const id of ids) m[id] = [...new Set([...(m[id] || []), tagId])]; this.save(null, m); },
  removeFrom(tagId, songId) { const m = this.map(); m[songId] = (m[songId] || []).filter((x) => x !== tagId); if (!m[songId].length) delete m[songId]; this.save(null, m); },
};
function tagColor(name) { let h = 0; for (const c of name.toLowerCase()) h = (h * 31 + c.charCodeAt(0)) >>> 0; return `hsl(${h % 360} 62% 58%)`; }
const tagBadge = (t, size = 50) => `<div class="tagbadge" style="width:${size}px;height:${size}px;background:linear-gradient(135deg, ${tagColor(t.name)}, color-mix(in srgb, ${tagColor(t.name)} 55%, transparent))">${icon("tag")}</div>`;

/** Sort menu + tag filter chips. scope = songs | pl | tag */
function sortTagBar(scope, sort, tagFilter, allowCustom, showTags = true) {
  const opts = Object.entries(SORTS).filter(([k]) => allowCustom || k !== "custom")
    .map(([k, v]) => `<option value="${k}" ${k === sort ? "selected" : ""}>${v}</option>`).join("");
  const tags = showTags ? Tags.all() : [];
  return `<div class="tabs chips" style="padding:4px 16px 8px">
    <label class="tab sortpill">${icon("sort")}<select data-sort="${scope}">${opts}</select></label>
    ${tags.length ? `<button class="tab${tagFilter ? "" : " on"}" data-tagfilter="" data-scope="${scope}">All</button>` +
      tags.map((t) => `<button class="tab${tagFilter === t.id ? " on" : ""}" data-tagfilter="${esc(t.id)}" data-scope="${scope}">
        <span class="dot" style="background:${tagColor(t.name)}"></span>${esc(t.name)}</button>`).join("") : ""}
  </div>`;
}

/** opts.trailing: "menu" (default) | "remove" | "edit" ; opts.pos / opts.last for edit mode */
function songRow(s, i, opts = {}) {
  const cur = Player.currentId() === s.id ? " current" : "";
  let end;
  if (opts.trailing === "remove") end = `<button class="iconbtn" data-remove="${esc(s.id)}" aria-label="Remove">${icon("close")}</button>`;
  else if (opts.trailing === "edit") end = moveButtons(`song:${opts.pos}`, opts.pos, opts.last, `data-remove="${esc(s.id)}"`);
  else end = `<div class="dur">${s.duration ? fmt(s.duration) : ""}</div><button class="iconbtn more" data-menu="${esc(s.id)}" aria-label="More">${icon("more")}</button>`;
  const anim = i < 24 ? ` anim" style="--i:${i}` : "";
  return `<div class="row${cur}${anim}" data-play="${i}">
    <div class="art" data-art="${esc(s.id)}">${icon("note")}</div>
    <div class="meta"><div class="t">${esc(s.title)}</div><div class="s">${esc(s.artist)} · ${esc(s.album)}</div></div>
    <span class="eq"><i></i><i></i><i></i></span>${end}</div>`;
}

/** ⤒ ↑ ↓ (and delete) buttons for edit mode. key identifies what moves. */
function moveButtons(key, pos, last, delAttr) {
  const b = (to, ic, label, on) => `<button class="iconbtn mv" ${on ? "" : "disabled"} data-move="${key}|${to}" aria-label="${label}">${icon(ic)}</button>`;
  return `<div class="mvrow">${b(0, "totop", "Move to top", pos > 0)}${b(pos - 1, "up", "Move up", pos > 0)}${b(pos + 1, "down2", "Move down", pos < last)}
    ${delAttr ? `<button class="iconbtn mv del" ${delAttr} aria-label="Remove">${icon("delete")}</button>` : ""}</div>`;
}

let currentList = []; // songs shown right now (what tapping a row plays)

function render() {
  $("tabs").innerHTML = TABS.map((t, i) => `<button class="tab${i === tab ? " on" : ""}" data-tab="${i}">${t}</button>`).join("");
  const main = $("main");
  const list = filtered();
  render.playCtx = null;

  if (!songs.length && tab !== T_PLAYLISTS) {
    const signed = !!store.get("signedIn");
    main.innerHTML = `<div class="empty"><div class="big">🎧</div>${signed && store.get("folder")
      ? "No songs yet. Add songs to your Drive music folder, then tap Sync."
      : "No songs yet. Sign in with Google and choose the shared music folder to get started."}
      <br><button class="pill primary" id="emptysync">Open sync</button></div>`;
    $("emptysync").onclick = () => openSheet("sync");

    return;
  }

  let html = "";
  if (openGroup) {
    currentList = openGroup.items;
    const round = tab === T_ARTISTS ? " round" : "";
    const heroArt = tab === T_FOLDERS ? `<div class="art">${icon("folder")}</div>`
      : `<div class="art${round}" data-art="${esc(openGroup.items[0].id)}">${icon("note")}</div>`;
    html += `<div class="detailhead"><button class="iconbtn" id="back">${icon("back")}</button></div>
      <div class="hero">${heroArt}<div class="meta"><h2 class="htitle">${esc(openGroup.title)}</h2>
      <div class="s" style="margin-top:4px">${esc(openGroup.sub)}</div></div></div>
      <div class="bar"><button class="pill primary" id="playall">${icon("play")}Play</button>
      <button class="pill" id="shuffleall">${icon("shuffle")}Shuffle</button></div>`;
    html += currentList.map((s, i) => songRow(s, i)).join("");
  } else if (tab === T_PLAYLISTS) {
    html += renderPlaylists();
  } else if (tab === T_TAGS) {
    html += renderTags();
  } else if (tab === T_SONGS) {
    let shown = songTagFilter ? Tags.songs(songTagFilter, list) : list;
    shown = sortSongs(shown, songSort);
    currentList = shown;
    if (!query.trim() && !songTagFilter && songs.length > 4) {
      render.recent = songs.slice().sort((a, b) => (b.addedAt || 0) - (a.addedAt || 0)).slice(0, 12);
      html += `<div class="section">Recently added</div><div class="carousel">${render.recent.map((s, i) => `
        <div class="card" data-recent="${i}"><div class="cover" data-art="${esc(s.id)}">${icon("note")}</div>
        <div class="t">${esc(s.title)}</div><div class="s">${esc(s.artist)}</div></div>`).join("")}</div>
        <div class="section">All songs</div>`;
    }
    html += sortTagBar("songs", songSort, songTagFilter, false);
    html += `<div class="bar"><button class="pill primary" id="shuffleall">${icon("shuffle")}Shuffle all</button>

      <span class="muted">${plural(shown.length)}</span></div>`;
    html += shown.length ? shown.map((s, i) => songRow(s, i)).join("") : `<div class="empty">No songs with that tag yet.</div>`;
  } else if (tab === T_ALBUMS || tab === T_ARTISTS) {
    currentList = [];
    const gs = groups(list);
    render.groups = gs;
    const round = tab === T_ARTISTS;
    html += `<div class="grid${round ? " three" : ""}">${gs.map((g, i) => `<div class="gcard" data-group="${i}" style="--i:${Math.min(i, 20)}">
      <div class="cover${round ? " round" : ""}" data-art="${esc(g.items[0].id)}">${icon("note")}</div>
      <div class="t">${esc(g.title)}</div><div class="s">${esc(g.sub)}</div></div>`).join("")}</div>`;
  } else {
    currentList = [];
    const gs = groups(list);
    render.groups = gs;
    html += gs.map((g, i) => `<div class="row anim" style="--i:${Math.min(i, 20)}" data-group="${i}">
      ${tab === T_FOLDERS ? `<div class="art">${icon("folder")}</div>` : `<div class="art" data-art="${esc(g.items[0].id)}">${icon("note")}</div>`}
      <div class="meta"><div class="t">${esc(g.title)}</div><div class="s">${esc(g.sub)}</div></div></div>`).join("");
  }
  main.innerHTML = html;
  main.querySelectorAll("[data-art]").forEach((el) => artObserver.observe(el));
  if ($("back")) $("back").onclick = () => { openGroup = null; render(); };
  if (tab === T_PLAYLISTS && !openGroup) bindPlaylists();
  if (tab === T_TAGS && !openGroup) bindTags();
  if ($("playall") && !$("playall").dataset.custom) $("playall").onclick = () => Player.playList(currentList.map((s) => s.id), -1, false);
  if ($("shuffleall") && !$("shuffleall").dataset.custom) $("shuffleall").onclick = () => Player.playList(currentList.map((s) => s.id), -1, true);
}

$("main").addEventListener("change", (e) => {
  const sel = e.target.closest("select[data-sort]");
  if (!sel) return;
  const v = sel.value, scope = sel.dataset.sort;
  if (scope === "songs") { songSort = v; store.set("songSort", v); }
  else if (scope === "pl") { plSort = v; if (v !== "custom") plEditing = false; }
  else tagSort = v;
  render();
});

$("main").addEventListener("click", (e) => {
  const t = (sel) => e.target.closest(sel);
  let el;
  if ((el = t("[data-menu]"))) { e.stopPropagation(); songMenu(el.dataset.menu); return; }
  if ((el = t("[data-import]"))) { e.stopPropagation(); startImport(); return; }
  if ((el = t("[data-syncnow]"))) { e.stopPropagation(); runSync(); render(); return; }
  if ((el = t("[data-move]"))) {
    e.stopPropagation();
    const [key, to] = el.dataset.move.split("|"), [kind, from] = key.split(":");
    if (kind === "song") Playlists.moveSong(openPlaylist, Number(from), Number(to));
    else Playlists.move(Number(from), Number(to));
    render(); return;
  }
  if ((el = t("[data-remove]"))) {
    e.stopPropagation();
    if (tab === T_TAGS && openTag) Tags.removeFrom(openTag, el.dataset.remove);
    else Playlists.remove(openPlaylist, el.dataset.remove);
    render(); return;
  }
  if ((el = t("[data-pldel]"))) { e.stopPropagation(); confirmDeletePlaylist(el.dataset.pldel); return; }
  if ((el = t("[data-friendadd]"))) {
    e.stopPropagation();
    const [email, pid] = el.dataset.friendadd.split("|");
    const f = Share.friends().find((x) => x.email === email), sp = f?.playlists.find((p) => p.id === pid);
    if (sp) { Playlists.copyFromFriend(f, sp); toast(`Added “${sp.name}”`); render(); }
    return;
  }
  if ((el = t("[data-tagfilter]"))) {
    const v = el.dataset.tagfilter || null;
    if (el.dataset.scope === "songs") songTagFilter = v; else { plTagFilter = v; if (v) plEditing = false; }
    render(); return;
  }
  if ((el = t("[data-playlist]"))) { if (plListEditing) return; openPlaylist = el.dataset.playlist; plSort = "custom"; plTagFilter = null; plEditing = false; render(); $("main").scrollTop = 0; return; }
  if ((el = t("[data-tagopen]"))) { openTag = el.dataset.tagopen; tagSort = "title"; render(); $("main").scrollTop = 0; return; }
  if ((el = t("[data-recent]"))) { Player.playList(render.recent.map((s) => s.id), Number(el.dataset.recent), false); return; }
  const row = t("[data-play],[data-group]");
  if (!row) return;
  if (row.dataset.play != null) {
    const ids = currentList.map((s) => s.id), i = Number(row.dataset.play);
    if (render.playCtx?.type === "playlist") playPlaylist(render.playCtx.pl, ids, i);
    else if (plEditing && tab === T_PLAYLISTS) return;
    else Player.playList(ids, i, false);
  } else { openGroup = render.groups[Number(row.dataset.group)]; render(); $("main").scrollTop = 0; }
});
$("tabs").addEventListener("click", (e) => {
  const b = e.target.closest("[data-tab]");
  if (!b) return;
  tab = Number(b.dataset.tab); store.set("tab", tab); openGroup = null; openPlaylist = null; openTag = null;
  plEditing = false; plListEditing = false; render(); $("main").scrollTop = 0;
});
$("q").addEventListener("input", (e) => { query = e.target.value; openGroup = null; render(); });

// ------------------------------------------------------------ playlists

const repeatToNum = (r) => (r === "one" ? 1 : r === "all" ? 2 : 0); // same numbers as the Samsung app
const repeatFromNum = (n) => (n === 1 ? "one" : n === 2 ? "all" : "off");

const Playlists = {
  all() { return store.get("playlists", []); },
  save(list) { store.set("playlists", list); },
  get(id) { return this.all().find((p) => p.id === id) || null; },
  newId() { return "p" + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); },
  create(name) {
    const p = { id: this.newId(), name: name.trim() || "New playlist", ids: [], shuffle: false, repeat: "off", shared: false };
    this.save([...this.all(), p]); return p;
  },
  update(id, fn) { this.save(this.all().map((p) => (p.id === id ? fn(p) : p))); },
  rename(id, name) { this.update(id, (p) => ({ ...p, name: name.trim() || p.name })); },
  delete(id) { this.save(this.all().filter((p) => p.id !== id)); },
  add(id, ids) { this.update(id, (p) => ({ ...p, ids: [...p.ids, ...ids.filter((x) => !p.ids.includes(x))] })); },
  remove(id, songId) { this.update(id, (p) => ({ ...p, ids: p.ids.filter((x) => x !== songId) })); },
  moveSong(id, from, to) {
    this.update(id, (p) => { const l = p.ids.slice(); const [x] = l.splice(from, 1); l.splice(Math.max(0, Math.min(to, l.length)), 0, x); return { ...p, ids: l }; });
  },
  move(from, to) { const l = this.all(); const [x] = l.splice(from, 1); l.splice(Math.max(0, Math.min(to, l.length)), 0, x); this.save(l); },
  setShuffle(id, on) { this.update(id, (p) => ({ ...p, shuffle: on })); },
  cycleRepeat(id) { this.update(id, (p) => ({ ...p, repeat: (p.repeat || "off") === "off" ? "all" : p.repeat === "all" ? "one" : "off" })); },
  setShared(id, on) { this.update(id, (p) => ({ ...p, shared: on })); },
  copyFromFriend(f, sp) {
    const p = { id: this.newId(), name: sp.name, ids: sp.songs.slice(), shuffle: !!sp.shuffle, repeat: repeatFromNum(sp.repeat),
      shared: false, copiedFrom: `${f.email}|${sp.id}`, ownerName: f.name };
    this.save([...this.all(), p]); return p;
  },
  makeCopy(pl) {
    const p = { ...pl, id: this.newId(), name: pl.name + " (my copy)", linkedFrom: null, copiedFrom: pl.linkedFrom, shared: false };
    this.save([...this.all(), p]); return p;
  },
};

function playPlaylist(pl, ids, idx, shuffleButton = false) {
  const sh = shuffleButton || !!pl.shuffle;
  Player.playList(ids, idx < 0 ? 0 : idx, sh, shuffleButton || (sh && idx < 0));
  Player.setRepeat(pl.repeat || "off");
}

function renderPlaylists() {
  const pl = openPlaylist && Playlists.get(openPlaylist);
  if (pl) return renderPlaylistDetail(pl);
  currentList = [];
  const lists = Playlists.all();
  const shareAll = !!store.get("shareAll");
  let html = `<div class="bar" style="flex-wrap:wrap"><button class="pill primary" id="plnew">+ New playlist</button>
    <button class="pill" id="plsharing">Sharing</button>
    ${lists.length > 1 || plListEditing ? `<button class="pill" id="pllistedit">${plListEditing ? "Done" : "Edit order"}</button>` : ""}</div>`;
  html += lists.length ? lists.map((p, i) => {
    const first = p.ids.find((id) => byId.has(id));
    const count = p.ids.filter((id) => byId.has(id)).length;
    const from = p.ownerName ? ` · from ${esc(p.ownerName)}${p.linkedFrom ? " (auto)" : ""}` : (p.shared || shareAll) ? " · shared" : "";
    const flags = (p.shuffle ? `<span class="flag">${icon("shuffle")}</span>` : "") + (p.repeat && p.repeat !== "off" ? `<span class="flag">${icon(p.repeat === "one" ? "repeat1" : "repeat")}</span>` : "");
    return `<div class="row anim" style="--i:${Math.min(i, 20)}" data-playlist="${esc(p.id)}">
      <div class="art" ${first ? `data-art="${esc(first)}"` : ""} style="${first ? "" : "background:var(--grad);color:var(--accent-ink)"}">${icon("queue")}</div>
      <div class="meta"><div class="t">${esc(p.name)}</div><div class="s">${plural(count)}${from} ${flags}</div></div>
      ${plListEditing ? moveButtons(`list:${i}`, i, lists.length - 1, `data-pldel="${esc(p.id)}"`) : ""}</div>`;
  }).join("") : `<div class="empty"><div class="big">✨</div>No playlists yet. Tap “New playlist”, then pick songs — you can filter by artist.</div>`;

  // Playlists friends shared that you haven't added yet
  const have = new Set(lists.flatMap((p) => [p.linkedFrom, p.copiedFrom].filter(Boolean)));
  for (const f of Share.friends()) {
    const notAdded = f.playlists.filter((sp) => !have.has(`${f.email}|${sp.id}`));
    if (!notAdded.length) continue;
    html += `<div class="label">From ${esc(f.name)}${f.device ? " · " + esc(f.device) : ""}</div>` + notAdded.map((sp) => `
      <div class="row"><div class="art" style="color:var(--a1)">${icon("queue")}</div>
      <div class="meta"><div class="t">${esc(sp.name)}</div><div class="s">${plural(sp.songs.length)} · shared by ${esc(f.name)}${
        sp.songs.some((id) => !byId.has(id)) ? ` · ${sp.songs.filter((id) => byId.has(id)).length} on ${ON_PHONE} so far` : ""}</div></div>
      <button class="pill primary" data-friendadd="${esc(f.email)}|${esc(sp.id)}">Add</button></div>`).join("");
  }
  return html;
}

function renderPlaylistDetail(pl) {
  const all = pl.ids.map((id, pos) => ({ pos, s: byId.get(id) })).filter((x) => x.s);
  let shown = plTagFilter ? all.filter((x) => Tags.of(x.s.id).has(plTagFilter)) : all;
  if (plSort !== "custom") { const sorted = sortSongs(shown.map((x) => x.s), plSort); shown = sorted.map((s) => shown.find((x) => x.s === s)); }
  currentList = shown.map((x) => x.s);
  render.playCtx = { type: "playlist", pl };
  const total = all.reduce((a, x) => a + (x.s.duration || 0), 0);
  const linked = !!pl.linkedFrom, shareAll = !!store.get("shareAll");
  const canEdit = plSort === "custom" && !plTagFilter && !linked;
  const label = linked ? `From ${esc(pl.ownerName || "a friend")} · auto-synced` : pl.ownerName ? `Playlist · from ${esc(pl.ownerName)}` : "Playlist";
  const first = all[0]?.s;
  const rep = pl.repeat || "off";
  let html = `<div class="detailhead"><button class="iconbtn" id="plback">${icon("back")}</button></div>
    <div class="hero"><div class="art" ${first ? `data-art="${esc(first.id)}"` : ""} style="${first ? "" : "background:var(--grad);color:var(--accent-ink)"}">${icon("queue")}</div>
      <div class="meta"><div class="kicker">${label}</div><h2 class="htitle">${esc(pl.name)}</h2>
      <div class="s" style="margin-top:4px">${plural(all.length)}${total ? " · " + fmt(total) : ""}</div></div></div>
    <div class="bar" style="flex-wrap:wrap">
      <button class="pill primary" id="playall" data-custom="1">${icon("play")}Play</button>
      ${linked ? `<button class="pill" id="plcopy">Make my own copy</button>` : `
        <button class="pill" id="pladd">+ Add songs</button>
        <button class="pill" id="pledit" ${canEdit || plEditing ? "" : "disabled"}>${plEditing ? "Done" : "Edit order"}</button>
        <button class="pill" id="plshare" ${shareAll ? "disabled" : ""}>${pl.shared || shareAll ? "Shared ✓" : "Share"}</button>
        <button class="pill" id="plrename">Rename</button>
        <button class="pill" id="pldelete">Delete</button>`}
    </div>
    <div class="bar" style="padding-top:0">
      <button class="stoggle${pl.shuffle ? " on" : ""}" id="plshuf">${icon("shuffle")}${pl.shuffle ? "Shuffle on" : "Shuffle off"}</button>
      <button class="stoggle${rep !== "off" ? " on" : ""}" id="plrep">${icon(rep === "one" ? "repeat1" : "repeat")}${rep === "all" ? "Repeat all" : rep === "one" ? "Repeat one" : "Repeat off"}</button>
    </div>`;
  if (all.length > 1) html += sortTagBar("pl", plSort, plTagFilter, true);
  const missing = pl.ids.filter((id) => !String(id).startsWith("local:") && !byId.has(id)).length;
  if (missing) html += `<div class="missing">${icon("sync")}<div><b>${plural(missing)} still downloading to ${ON_PHONE}</b>
    <div class="muted">${syncing ? "Downloading now — keep Drive Music open." : "They'll appear here as soon as they're downloaded."}</div></div>
    ${syncing ? "" : `<button class="pill primary" data-syncnow="1">Get them</button>`}</div>`;
  if (linked) html += `<div class="note">This playlist updates automatically when ${esc(pl.ownerName || "your friend")} changes it. Tap “Make my own copy” to edit it.</div>`;
  if (plEditing) html += `<div class="note">Use ⤒ to move a song to the top, or ↑ ↓ to move it one place.</div>`;
  if (!all.length) html += `<div class="empty">No songs yet. Tap “Add songs”.</div>`;
  else if (!shown.length) html += `<div class="empty">No songs in this playlist have that tag.</div>`;
  html += shown.map((x, i) => songRow(x.s, i, plEditing ? { trailing: "edit", pos: x.pos, last: all.length - 1 } : {})).join("");
  return html;
}

function nameDialog(title, initial, confirm, done, placeholder = "Playlist name") {
  dialog(`<h3>${esc(title)}</h3>
    <input id="plname" type="text" value="${esc(initial)}" placeholder="${esc(placeholder)}" autocomplete="off" class="textin">
    <button class="btn primary" id="plok">${esc(confirm)}</button><button class="btn" data-close>Cancel</button>`, () => {
    const input = $("plname"); input.focus();
    const ok = () => { if (input.value.trim()) { closeDialog(); done(input.value); } };
    $("plok").onclick = ok;
    input.onkeydown = (e) => { if (e.key === "Enter") ok(); };
  });
}

function confirmDeletePlaylist(id) {
  const p = Playlists.get(id);
  if (!p) return;
  dialog(`<h3>Delete “${esc(p.name)}”?</h3><p class="muted">The songs stay on ${ON_PHONE}; only the playlist is deleted.</p>
    <button class="btn danger" id="pldel">Delete</button><button class="btn" data-close>Cancel</button>`, () => {
    $("pldel").onclick = () => { Playlists.delete(p.id); if (openPlaylist === p.id) openPlaylist = null; closeDialog(); render(); Share.queue(); };
  });
}

function bindPlaylists() {
  const on = (id, fn) => { if ($(id)) $(id).onclick = fn; };
  on("plnew", () => nameDialog("New playlist", "", "Create", (name) => {
    const p = Playlists.create(name); openPlaylist = p.id; render(); Share.queue();
    openPicker({ title: "Add songs", subtitle: `to ${p.name}`, already: new Set(), onAdd: (ids) => { Playlists.add(p.id, ids); Share.queue(); } });
  }));
  on("plsharing", () => openSharing());
  on("pllistedit", () => { plListEditing = !plListEditing; render(); });
  on("plback", () => { openPlaylist = null; plEditing = false; render(); });
  const pl = openPlaylist && Playlists.get(openPlaylist);
  if (!pl) return;
  on("playall", () => playPlaylist(pl, currentList.map((s) => s.id), -1));
  on("plcopy", () => { const c = Playlists.makeCopy(pl); openPlaylist = c.id; render(); toast("Copy made — it's yours to edit"); });
  on("pladd", () => openPicker({ title: "Add songs", subtitle: `to ${pl.name}`, already: new Set(pl.ids), onAdd: (ids) => { Playlists.add(pl.id, ids); Share.queue(); } }));
  on("pledit", () => { plEditing = !plEditing; render(); });
  on("plshare", () => { Playlists.setShared(pl.id, !pl.shared); render(); Share.queue(); toast(pl.shared ? "Stopped sharing" : "Shared with friends"); });
  on("plrename", () => nameDialog("Rename playlist", pl.name, "Save", (name) => { Playlists.rename(pl.id, name); render(); Share.queue(); }));
  on("pldelete", () => confirmDeletePlaylist(pl.id));
  on("plshuf", () => { Playlists.setShuffle(pl.id, !pl.shuffle); render(); Share.queue(); });
  on("plrep", () => { Playlists.cycleRepeat(pl.id); render(); Share.queue(); });
}

// ------------------------------------------------------------ tags tab

function renderTags() {
  const tag = openTag && Tags.get(openTag);
  if (tag) {
    const list = sortSongs(Tags.songs(tag.id), tagSort);
    currentList = list;
    return `<div class="detailhead"><button class="iconbtn" id="tagback">${icon("back")}</button></div>
      <div class="hero">${tagBadge(tag, 110)}<div class="meta"><div class="kicker" style="color:${tagColor(tag.name)}">Tag</div>
        <h2 class="htitle">${esc(tag.name)}</h2><div class="s" style="margin-top:4px">${plural(list.length)}</div></div></div>
      <div class="bar" style="flex-wrap:wrap">
        <button class="pill primary" id="playall">${icon("play")}Play</button>
        <button class="pill" id="shuffleall">${icon("shuffle")}Shuffle</button>
        <button class="pill" id="tagadd">+ Tag songs</button>
        <button class="pill" id="tagrename">Rename</button>
        <button class="pill" id="tagdelete">Delete tag</button></div>` +
      (list.length > 1 ? sortTagBar("tag", tagSort, null, false, false) : "") +
      (list.length ? list.map((s, i) => songRow(s, i, { trailing: "remove" })).join("") : `<div class="empty">No songs have this tag yet.</div>`);
  }
  currentList = [];
  const tags = Tags.all();
  return `<div class="bar"><button class="pill primary" id="tagnew">+ New tag</button></div>` +
    (tags.length ? tags.map((t, i) => `<div class="row anim" style="--i:${Math.min(i, 20)}" data-tagopen="${esc(t.id)}">
      ${tagBadge(t)}<div class="meta"><div class="t">${esc(t.name)}</div><div class="s">${plural(Tags.songs(t.id).length)}</div></div></div>`).join("")
    : `<div class="empty"><div class="big">🏷️</div>Make tags like “Rock” or “Gym” and put them on songs. Then find those songs here, or filter by tag on the Songs tab and in playlists.<br><br>Tip: tap ⋯ on any song to tag it.</div>`);
}

function bindTags() {
  const on = (id, fn) => { if ($(id)) $(id).onclick = fn; };
  on("tagnew", () => nameDialog("New tag", "", "Create", (name) => {
    const t = Tags.create(name); openTag = t.id; render();
    openPicker({ title: "Tag songs", subtitle: `as “${t.name}”`, already: new Set(), onAdd: (ids) => Tags.addTo(t.id, ids) });
  }, "e.g. Rock, Gym, Chill"));
  on("tagback", () => { openTag = null; render(); });
  const tag = openTag && Tags.get(openTag);
  if (!tag) return;
  on("tagadd", () => openPicker({ title: "Tag songs", subtitle: `as “${tag.name}”`, already: new Set(Tags.songs(tag.id).map((s) => s.id)), onAdd: (ids) => Tags.addTo(tag.id, ids) }));
  on("tagrename", () => nameDialog("Rename tag", tag.name, "Save", (name) => { Tags.rename(tag.id, name); render(); }, "Tag name"));
  on("tagdelete", () => dialog(`<h3>Delete tag “${esc(tag.name)}”?</h3><p class="muted">The songs stay; only the tag is removed from them.</p>
    <button class="btn danger" id="tagdel">Delete</button><button class="btn" data-close>Cancel</button>`, () => {
    $("tagdel").onclick = () => { Tags.delete(tag.id); openTag = null; closeDialog(); render(); };
  }));
}

// ------------------------------------------------------------ song ⋯ menu

function songMenu(id) {
  const s = byId.get(id);
  if (!s) return;
  const draw = () => {
    const mine = Tags.of(id);
    dialog(`<div class="row" style="padding:0 0 8px;min-height:0"><div class="art" data-art="${esc(id)}">${icon("note")}</div>
        <div class="meta"><div class="t" style="font-weight:700">${esc(s.title)}</div><div class="s">${esc(s.artist)}</div></div></div>
      <div class="list">
        <div class="opt" id="mnext">${icon("queue")}Play next</div>
        ${s.local ? `<div class="opt" id="mremove" style="color:#ff7a86">${icon("delete")}Remove from ${ON_PHONE}</div>` : ""}
        <div class="label" style="margin:10px 18px 6px">Tags</div>
        <div class="tagwrap">${Tags.all().map((t) => `<button class="tab${mine.has(t.id) ? " on" : ""}" data-tog="${esc(t.id)}"><span class="dot" style="background:${tagColor(t.name)}"></span>${esc(t.name)}</button>`).join("")}
          <button class="tab" id="mnewtag">+ New tag</button></div>
        <div class="label" style="margin:16px 18px 2px">Add to playlist</div>
        ${Playlists.all().filter((p) => !p.linkedFrom).map((p) => `<div class="opt" data-addpl="${esc(p.id)}"><span class="t" style="flex:1">${esc(p.name)}</span>${p.ids.includes(id) ? `<span style="color:var(--a1)">✓</span>` : ""}</div>`).join("")}
        <div class="opt" id="mnewpl" style="color:var(--a1);font-weight:700">+ New playlist</div>
      </div><button class="btn" data-close>Close</button>`, (box) => {
      box.querySelectorAll("[data-art]").forEach((el) => artObserver.observe(el));
      $("mnext").onclick = () => { Player.playNext(id); closeDialog(); toast("Playing next"); };
      if ($("mremove")) $("mremove").onclick = async () => {
        await DB.delAudio(id); await DB.delArt(id); await DB.delSong(id);
        artUrls.delete(id); closeDialog(); await loadLibrary(); toast("Removed");
      };
      box.querySelectorAll("[data-tog]").forEach((b) => b.onclick = () => { Tags.toggle(id, b.dataset.tog); draw(); render(); });
      box.querySelectorAll("[data-addpl]").forEach((b) => b.onclick = () => { Playlists.add(b.dataset.addpl, [id]); Share.queue(); draw(); render(); });
      $("mnewtag").onclick = () => nameDialog("New tag", "", "Create", (name) => { const t = Tags.create(name); if (!Tags.of(id).has(t.id)) Tags.toggle(id, t.id); render(); songMenu(id); }, "e.g. Rock, Gym, Chill");
      $("mnewpl").onclick = () => nameDialog("New playlist", "", "Create", (name) => { const p = Playlists.create(name); Playlists.add(p.id, [id]); Share.queue(); render(); songMenu(id); });
    });
  };
  draw();
}

// ------------------------------------------------------------ song picker (playlists and tags)

/** Pick songs: search, filter by artist (detected automatically) or tag, select all shown. */
function openPicker({ title, subtitle, already, onAdd }) {
  const selected = new Set();
  const artists = artistGroups(songs);
  let artist = null, tagF = null, q = "";
  const sheet = $("add");
  sheet.innerHTML = `
    <div class="sheethead">
      <button class="iconbtn" id="addclose" aria-label="Cancel">${icon("close")}</button>
      <div class="title"><div class="t">${esc(title)}</div><div class="s" style="font-weight:500">${esc(subtitle)}</div></div>
      <button class="pill primary" id="adddone" style="margin-right:8px">Add</button>
    </div>
    <div style="padding:4px 12px 0"><label class="search">${icon("search")}<input id="addq" type="search" placeholder="Search songs" autocomplete="off"></label></div>
    <div class="tabs chips" id="addchips" style="padding:10px 12px 2px"></div>
    <div class="tabs chips" id="addtags" style="padding:6px 12px 4px"></div>
    <div class="bar" style="padding-top:4px"><span class="muted" id="addcount" style="flex:1"></span><button class="pill" id="addall">Select all shown</button></div>
    <div class="sheetbody" id="addlist" style="padding:0"></div>`;
  const shown = () => {
    let base = artist ? (artists.find((a) => a.name === artist)?.items || []) : songs;
    if (tagF) base = Tags.songs(tagF, base);
    const qq = q.trim().toLowerCase();
    return qq ? base.filter((s) => (s.title + " " + s.artist + " " + s.album).toLowerCase().includes(qq)) : base;
  };
  const drawChips = () => {
    $("addchips").innerHTML = `<button class="tab${artist ? "" : " on"}" data-artist="">All artists</button>` +
      artists.map((a) => `<button class="tab${artist === a.name ? " on" : ""}" data-artist="${esc(a.name)}">${esc(a.name)} · ${a.items.length}</button>`).join("");
    const tags = Tags.all();
    $("addtags").style.display = tags.length ? "" : "none";
    $("addtags").innerHTML = `<button class="tab${tagF ? "" : " on"}" data-ptag="">Any tag</button>` +
      tags.map((t) => `<button class="tab${tagF === t.id ? " on" : ""}" data-ptag="${esc(t.id)}"><span class="dot" style="background:${tagColor(t.name)}"></span>${esc(t.name)}</button>`).join("");
  };
  const drawCount = (list = shown()) => {
    $("addcount").textContent = `${list.length} shown · ${selected.size} selected`;
    $("adddone").textContent = selected.size ? `Add ${selected.size}` : "Add";
    $("adddone").disabled = !selected.size;
  };
  const drawList = () => {
    const list = shown();
    $("addlist").innerHTML = list.map((s) => {
      const inA = already.has(s.id);
      return `<label class="row" style="${inA ? "opacity:.55" : ""}">
        <div class="art" data-art="${esc(s.id)}">${icon("note")}</div>
        <div class="meta"><div class="t">${esc(s.title)}</div><div class="s">${esc(s.artist)} · ${esc(s.album)}</div></div>
        <input type="checkbox" data-id="${esc(s.id)}" ${inA || selected.has(s.id) ? "checked" : ""} ${inA ? "disabled" : ""}></label>`;
    }).join("") || `<div class="empty">No songs match.</div>`;
    $("addlist").querySelectorAll("[data-art]").forEach((el) => artObserver.observe(el));
    drawCount(list);
  };
  drawChips(); drawList();
  sheet.classList.add("show");
  $("addclose").onclick = () => sheet.classList.remove("show");
  $("adddone").onclick = () => {
    if (!selected.size) return;
    onAdd(songs.filter((s) => selected.has(s.id)).map((s) => s.id));
    sheet.classList.remove("show");
    toast(`Added ${plural(selected.size)}`);
    render();
  };
  $("addq").oninput = (e) => { q = e.target.value; drawList(); };
  $("addchips").onclick = (e) => { const b = e.target.closest("[data-artist]"); if (!b) return; artist = b.dataset.artist || null; drawChips(); drawList(); $("addlist").scrollTop = 0; };
  $("addtags").onclick = (e) => { const b = e.target.closest("[data-ptag]"); if (!b) return; tagF = b.dataset.ptag || null; drawChips(); drawList(); $("addlist").scrollTop = 0; };
  $("addlist").onchange = (e) => {
    const cb = e.target.closest("input[data-id]");
    if (!cb) return;
    if (cb.checked) selected.add(cb.dataset.id); else selected.delete(cb.dataset.id);
    drawCount();
  };
  $("addall").onclick = () => {
    const ids = shown().map((s) => s.id).filter((id) => !already.has(id));
    const allOn = ids.every((id) => selected.has(id));
    ids.forEach((id) => (allOn ? selected.delete(id) : selected.add(id)));
    drawList();
  };
}

// ------------------------------------------------------------ playlist sharing (works with the Samsung app)

const Share = (() => {
  const FOLDER_NAME = "Drive Music Playlists", PREFIX = "playlists-";
  const qs = (s) => s.replace(/\\/g, "\\\\").replace(/'/g, "\\'");
  let busy = false, timer = null;

  async function call(url, method = "GET", body = null, type = null) {
    const tok = Auth.token();
    if (!tok) throw new AuthError("Signed out");
    const headers = { Authorization: "Bearer " + tok };
    if (type) headers["Content-Type"] = type;
    const res = await fetch(url, { method, headers, body });
    if (res.status === 401) { store.del("token"); throw new AuthError("Sign-in expired"); }
    const text = await res.text();
    if (!res.ok) throw new Error(`Google Drive error ${res.status}: ${text.slice(0, 200)}`);
    return text;
  }
  const json = async (...a) => JSON.parse((await call(...a)) || "{}");

  async function findChild(parent, name, folder) {
    const q = `'${parent}' in parents and name='${qs(name)}' and trashed=false and mimeType${folder ? "=" : "!="}'${FOLDER}'`;
    const j = await json(`${FILES}?q=${encodeURIComponent(q)}&fields=files(id)&supportsAllDrives=true&includeItemsFromAllDrives=true`);
    return j.files?.[0]?.id || null;
  }
  async function create(parent, name, mimeType) {
    const j = await json(`${FILES}?supportsAllDrives=true&fields=id`, "POST", JSON.stringify({ name, mimeType, parents: [parent] }), "application/json; charset=UTF-8");
    return j.id;
  }
  async function sharesFolder(musicId, allowCreate) {
    const found = await findChild(musicId, FOLDER_NAME, true);
    if (found || !allowCreate) return found;
    const caps = await json(`${FILES}/${encodeURIComponent(musicId)}?fields=capabilities(canAddChildren)&supportsAllDrives=true`).catch(() => ({}));
    return caps.capabilities?.canAddChildren ? create(musicId, FOLDER_NAME, FOLDER) : null;
  }

  function friends() { return store.get("friends", []); }

  /** Friend's playlists with auto-add on follow their version exactly. */
  function applyAutoAdd() {
    const auto = new Set(store.get("autoAdd", []));
    const cur = Playlists.all();
    const wanted = new Map();
    for (const f of friends().filter((f) => auto.has(f.email))) for (const sp of f.playlists) {
      const key = `${f.email}|${sp.id}`, ex = cur.find((p) => p.linkedFrom === key);
      wanted.set(key, { id: ex?.id || Playlists.newId(), name: sp.name, ids: sp.songs.slice(), shuffle: !!sp.shuffle,
        repeat: repeatFromNum(sp.repeat), shared: false, linkedFrom: key, ownerName: f.name });
    }
    const out = [];
    for (const p of cur) {
      if (!p.linkedFrom) out.push(p);
      else if (wanted.has(p.linkedFrom)) { out.push(wanted.get(p.linkedFrom)); wanted.delete(p.linkedFrom); }
    }
    out.push(...wanted.values());
    if (JSON.stringify(out) !== JSON.stringify(cur)) Playlists.save(out);
  }

  function setAutoAdd(email, on) {
    const s = new Set(store.get("autoAdd", []));
    on ? s.add(email) : s.delete(email);
    store.set("autoAdd", [...s]);
    if (on) applyAutoAdd();
    else Playlists.save(Playlists.all().map((p) => (p.linkedFrom?.startsWith(email + "|") ? { ...p, linkedFrom: null, copiedFrom: p.linkedFrom } : p)));
  }

  async function run() {
    const folder = store.get("folder");
    if (!folder || !Auth.token() || busy) return;
    busy = true;
    try {
      const me = (await json("https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress)")).user || {};
      store.set("me", { email: me.emailAddress, name: me.displayName || me.emailAddress });
      const shares = await sharesFolder(folder.id, true);
      if (!shares) {
        store.set("shareStatus", "Playlist sharing isn't set up for this folder yet. Ask the person who owns the music folder to open Drive Music → Playlists → Sharing and invite you.");
        return;
      }
      // my shared playlists → my file (same format as the Samsung app)
      const shareAll = !!store.get("shareAll");
      const mine = Playlists.all().filter((p) => !p.linkedFrom && (p.shared || shareAll));
      const body = { email: me.emailAddress, name: me.displayName || me.emailAddress, device: `${DEVICE} (web app)`, updated: Date.now(),
        playlists: mine.map((p) => ({ id: p.id, name: p.name, songs: p.ids.filter((x) => !String(x).startsWith("local:")), shuffle: !!p.shuffle, repeat: repeatToNum(p.repeat) })) };
      const sig = JSON.stringify({ ...body, updated: 0 });
      const myName = `${PREFIX}${me.emailAddress}.json`;
      if (sig !== store.get("lastShareSig")) {
        const id = (await findChild(shares, myName, false)) || (await create(shares, myName, "application/json"));
        await call(`https://www.googleapis.com/upload/drive/v3/files/${encodeURIComponent(id)}?uploadType=media&supportsAllDrives=true`,
          "PATCH", JSON.stringify(body), "application/json; charset=UTF-8");
        store.set("lastShareSig", sig);
      }
      // friends' files
      const q = `'${shares}' in parents and name contains '${PREFIX}' and trashed=false`;
      const files = (await json(`${FILES}?q=${encodeURIComponent(q)}&fields=files(id,name)&pageSize=200&supportsAllDrives=true&includeItemsFromAllDrives=true`)).files || [];
      const list = [];
      for (const f of files.filter((f) => f.name.startsWith(PREFIX) && f.name !== myName)) {
        try {
          const d = JSON.parse(await call(`${FILES}/${encodeURIComponent(f.id)}?alt=media&supportsAllDrives=true`));
          if (d.email && d.email !== me.emailAddress) {
            list.push({ email: d.email, name: d.name || d.email, device: d.device || "", updated: d.updated || 0,
              playlists: (d.playlists || []).map((p) => ({ id: p.id, name: p.name || "Playlist", songs: p.songs || [], shuffle: !!p.shuffle, repeat: p.repeat || 0 })) });
          }
        } catch {}
      }
      list.sort((a, b) => a.name.localeCompare(b.name));
      store.set("friends", list);
      applyAutoAdd();
      store.set("shareStatus", (mine.length ? `Sharing ${plural(mine.length, "playlist")}.` : "You're not sharing any playlists yet.") +
        (list.length ? " Friends: " + list.map((f) => `${f.name} (${f.playlists.length})`).join(", ") + "." : ""));
    } catch (e) {
      if (!(e instanceof AuthError)) log("Playlist sharing: " + e.message);
      throw e;
    } finally {
      busy = false;
      if (tab === T_PLAYLISTS) render();
      if ($("share").classList.contains("show")) drawSharing();
    }
  }

  /** Run soon after a change (quietly; only when signed in). */
  function queue() { clearTimeout(timer); timer = setTimeout(() => { if (Auth.token()) run().catch(() => {}); }, 1500); }

  async function invite(email) {
    const folder = store.get("folder");
    if (!folder) throw new Error("Choose your music folder first (Sync screen).");
    const shares = await sharesFolder(folder.id, true);
    if (!shares) throw new Error("Only the owner of the music folder can invite people.");
    const perm = (role, id) => call(`${FILES}/${encodeURIComponent(id)}/permissions?sendNotificationEmail=false&supportsAllDrives=true`, "POST",
      JSON.stringify({ role, type: "user", emailAddress: email.trim() }), "application/json; charset=UTF-8");
    await perm("reader", folder.id).catch(() => {});
    await perm("writer", shares);
    log(`Invited ${email} (music folder + shared playlists)`);
  }

  return { run, queue, invite, friends, setAutoAdd, applyAutoAdd, get busy() { return busy; } };
})();

function openSharing() { $("share").classList.add("show"); drawSharing(); if (Auth.token()) Share.run().catch(() => {}); }

function drawSharing() {
  const me = store.get("me") || {};
  const shareAll = !!store.get("shareAll");
  const auto = new Set(store.get("autoAdd", []));
  const friends = Share.friends();
  const signed = !!Auth.token();
  $("share").innerHTML = `
    <div class="sheethead">
      <button class="iconbtn" id="shareclose" aria-label="Back">${icon("back")}</button>
      <div class="title">Playlist sharing</div><div style="width:44px"></div>
    </div>
    <div class="sheetbody">
      <p class="muted">Playlists are shared through your Google Drive music folder, so your phone and your friend's phone see the same playlists — iPhone or Samsung.</p>
      ${signed ? "" : `<div class="card2"><h3>Sign in to share</h3><div class="muted">Sharing needs Google Drive.</div><button class="btn primary" id="sharesignin">Sign in with Google</button></div>`}
      <div class="card2">
        <h3>${esc(me.name || "You")}</h3>${me.email ? `<div class="muted">${esc(me.email)}</div>` : ""}
        <label class="toggle"><div><b>Share all my playlists</b><div class="muted">Every playlist you make is shared automatically.</div></div>
          <input type="checkbox" class="switch" id="shareall" ${shareAll ? "checked" : ""}></label>
        <div class="muted" style="margin-top:6px">Or share them one by one with the Share button on a playlist.</div>
      </div>
      <div class="label" style="margin:22px 0 0">Friends</div>
      ${friends.length ? friends.map((f) => `<div class="card2">
        <div style="display:flex;align-items:center;gap:12px"><div class="avatar" style="background:${tagColor(f.email)}">${esc(f.name.slice(0, 1).toUpperCase())}</div>
          <div><b>${esc(f.name)}</b><div class="muted">${plural(f.playlists.length, "shared playlist")}${f.device ? " · " + esc(f.device) : ""}</div></div></div>
        <label class="toggle"><div><b>Automatically add their playlists</b><div class="muted">Their shared playlists appear in your library and stay exactly in sync. Otherwise add them one at a time from the Playlists tab.</div></div>
          <input type="checkbox" class="switch" data-auto="${esc(f.email)}" ${auto.has(f.email) ? "checked" : ""}></label></div>`).join("")
      : `<div class="card2"><b>No friends here yet.</b><div class="muted">Once your friend opens Drive Music and syncs, they'll show up here.</div></div>`}
      <div class="label" style="margin:22px 0 0">Invite a friend</div>
      <div class="card2"><div class="muted">Only needed once, by the person who owns the music folder. Enter your friend's Gmail: they get view access to the music and can share playlists back.</div>
        <input id="inviteemail" type="email" class="textin" placeholder="friend@gmail.com" autocomplete="off" style="margin-top:10px">
        <button class="btn primary" id="invitebtn">Invite</button></div>
      <p class="muted" id="sharestatus">${esc(Share.busy ? "Syncing playlists…" : store.get("shareStatus") || "")}</p>
      <button class="btn" id="sharesync" ${signed ? "" : "disabled"}>${Share.busy || syncing ? "Syncing…" : "Sync songs & playlists now"}</button>
      <div style="height:30px"></div>
    </div>`;
  $("shareclose").onclick = () => { $("share").classList.remove("show"); render(); };
  if ($("sharesignin")) $("sharesignin").onclick = () => Auth.signIn("sharing");
  $("shareall").onchange = (e) => { store.set("shareAll", e.target.checked); Share.queue(); render(); };
  $("share").querySelectorAll("[data-auto]").forEach((cb) => cb.onchange = () => { Share.setAutoAdd(cb.dataset.auto, cb.checked); render(); toast(cb.checked ? "Their playlists will be added automatically" : "Auto-add off — added playlists are now yours"); });
  $("sharesync").onclick = () => { $("sharestatus").textContent = "Syncing songs and playlists…"; runSync({ openPanel: false }); };
  $("invitebtn").onclick = async () => {
    const email = $("inviteemail").value.trim();
    if (!email.includes("@")) return toast("Enter a Gmail address");
    $("sharestatus").textContent = "Inviting…";
    try { await Share.invite(email); $("sharestatus").textContent = `Invited ${email}. On their phone they open Drive Music, sign in, and pick your music folder under “Shared with me”.`; }
    catch (e) { $("sharestatus").textContent = e instanceof AuthError ? "Sign in again first." : "Couldn't invite: " + e.message; }
  };
}

// ------------------------------------------------------------ player

const audio = $("audio");

const Player = (() => {
  let ids = [];          // queue, original order
  let order = [];        // play order (indices into ids); shuffled when shuffle is on
  let pos = -1;          // position in `order`
  let shuffle = store.get("shuffle", false);
  let repeat = store.get("repeat", "off"); // off | all | one
  let curUrl = null, next = null; // next = {id, url} prepared ahead so it can start instantly with the screen off
  let sleepAt = 0, sleepTimer = null;

  const currentId = () => (pos >= 0 && pos < order.length ? ids[order[pos]] : null);

  function makeOrder(startIdx) {
    order = ids.map((_, i) => i);
    if (shuffle) {
      for (let i = order.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [order[i], order[j]] = [order[j], order[i]]; }
      const at = order.indexOf(startIdx);
      if (at > 0) [order[0], order[at]] = [order[at], order[0]];
      pos = 0;
    } else {
      pos = startIdx;
    }
  }

  async function urlFor(id) {
    const s = byId.get(id);
    const buf = await DB.audio(id);
    if (!buf) throw new Error("Song file missing — try syncing again");
    return URL.createObjectURL(new Blob([buf], { type: s?.mime || AUDIO_EXT[ext(s?.name || "")] || "audio/mpeg" }));
  }

  function nextPos() {
    if (!order.length) return -1;
    if (pos + 1 < order.length) return pos + 1;
    return repeat === "all" ? 0 : -1;
  }

  async function prepareNext() {
    const np = nextPos();
    const id = np >= 0 ? ids[order[np]] : null;
    if (next && next.id === id) return;
    if (next) { URL.revokeObjectURL(next.url); next = null; }
    if (!id || id === currentId()) return;
    try { next = { id, url: await urlFor(id) }; } catch { next = null; }
  }

  async function load(autoplay, startAt = 0) {
    const id = currentId();
    if (!id) return;
    let url;
    if (next && next.id === id) { url = next.url; next = null; } // already prepared → no delay
    else {
      try { url = await urlFor(id); } catch (e) { toast(e.message); return; }
    }
    if (curUrl) URL.revokeObjectURL(curUrl);
    curUrl = url;
    audio.src = url;
    if (startAt) {
      const seek = () => { audio.currentTime = startAt; audio.removeEventListener("loadedmetadata", seek); };
      audio.addEventListener("loadedmetadata", seek);
    }
    if (autoplay) audio.play().catch(() => {});
    registerMediaControls();
    updateUI();
    updateMediaSession();
    save();
    prepareNext();
  }

  /** startIdx < 0 = from the start (a random song when shuffling). */
  function playList(list, startIdx, shuffled, randomStart = shuffled) {
    if (!list.length) return;
    ids = list.slice();
    shuffle = shuffled; store.set("shuffle", shuffle);
    makeOrder(randomStart || startIdx < 0 && shuffled ? Math.floor(Math.random() * ids.length) : Math.max(0, startIdx));
    if (next) { URL.revokeObjectURL(next.url); next = null; }
    load(true);
  }

  function toggle() {
    if (!currentId()) return;
    if (audio.paused) audio.play().catch(() => {}); else audio.pause();
  }

  function goNext(auto = false) {
    if (!order.length) return;
    if (auto && repeat === "one") { audio.currentTime = 0; audio.play().catch(() => {}); return; }
    const np = nextPos();
    if (np < 0) { // end of the list
      if (auto) { audio.pause(); pos = 0; load(false); return; }
      pos = 0;
    } else pos = np;
    load(true);
  }

  function goPrev() {
    if (!order.length) return;
    if (audio.currentTime > 3) { audio.currentTime = 0; return; }
    pos = pos > 0 ? pos - 1 : (repeat === "all" ? order.length - 1 : 0);
    load(true);
  }

  function setShuffle(on) {
    const cur = order[pos];
    shuffle = on; store.set("shuffle", on);
    if (ids.length) makeOrder(cur);
    if (next) { URL.revokeObjectURL(next.url); next = null; }
    prepareNext(); updateUI(); save();
  }

  function setRepeat(mode) { repeat = mode; store.set("repeat", repeat); prepareNext(); updateUI(); }

  /** Queue a song right after the current one. */
  function playNext(id) {
    if (!currentId()) { playList([id], 0, false); return; }
    ids.push(id);
    order.splice(pos + 1, 0, ids.length - 1);
    if (next) { URL.revokeObjectURL(next.url); next = null; }
    prepareNext(); save();
  }

  function cycleRepeat() {
    repeat = repeat === "off" ? "all" : repeat === "all" ? "one" : "off";
    store.set("repeat", repeat);
    prepareNext(); updateUI();
  }

  function setSleep(minutes) {
    clearTimeout(sleepTimer);
    sleepAt = minutes > 0 ? Date.now() + minutes * 60000 : 0;
    if (sleepAt) sleepTimer = setTimeout(() => { audio.pause(); sleepAt = 0; updateUI(); }, minutes * 60000);
    updateUI();
  }
  const checkSleep = () => { if (sleepAt && Date.now() >= sleepAt) { audio.pause(); sleepAt = 0; updateUI(); } };

  function save() {
    store.set("queue", { ids, order, pos, time: audio.currentTime || 0 });
  }

  function restore() {
    const q = store.get("queue");
    if (!q || !q.ids?.length) return;
    // drop songs that no longer exist
    const keep = q.ids.map((id) => byId.has(id));
    if (!keep.some(Boolean)) return;
    ids = q.ids;
    order = q.order?.length === ids.length ? q.order : ids.map((_, i) => i);
    pos = Math.min(Math.max(q.pos || 0, 0), order.length - 1);
    if (!byId.has(currentId())) { pos = order.findIndex((i) => byId.has(ids[i])); }
    load(false, q.time || 0);
  }

  // ---- Lock screen, Control Center, AirPods / earbuds / car controls ----
  async function updateMediaSession() {
    if (!("mediaSession" in navigator)) return;
    const s = byId.get(currentId());
    if (!s) return;
    const art = await artUrl(s.id);
    registerMediaControls();
    navigator.mediaSession.metadata = new MediaMetadata({
      title: s.title, artist: s.artist, album: s.album,
      artwork: art ? [{ src: art, sizes: "320x320", type: "image/jpeg" }] : [{ src: "icon-512.png", sizes: "512x512", type: "image/png" }],
    });
  }
  /**
   * Lock screen, Control Center, earbuds, car: previous / play-pause / next SONG.
   * iPhone shows ±10-second buttons instead unless the "skip 10s" actions are explicitly switched off,
   * and it forgets the handlers whenever a new song loads — so this runs again on every song and every play.
   */
  function registerMediaControls() {
    if (!("mediaSession" in navigator)) return;
    const ms = navigator.mediaSession;
    const set = (a, h) => { try { ms.setActionHandler(a, h); } catch {} };
    set("seekbackward", null);
    set("seekforward", null);
    set("play", () => audio.play().catch(() => {}));
    set("pause", () => audio.pause());
    set("stop", () => audio.pause());
    set("previoustrack", () => goPrev());   // earbud triple-tap / lock-screen back
    set("nexttrack", () => goNext());       // earbud double-tap / lock-screen forward
    set("seekto", (d) => { if (d.seekTime != null) { audio.currentTime = d.seekTime; updatePosition(); } });
  }
  registerMediaControls();
  function updatePosition() {
    if (!("mediaSession" in navigator) || !navigator.mediaSession.setPositionState) return;
    if (!isFinite(audio.duration) || audio.duration <= 0) return;
    try {
      navigator.mediaSession.setPositionState({ duration: audio.duration, playbackRate: audio.playbackRate || 1, position: Math.min(audio.currentTime, audio.duration) });
    } catch {}
  }

  audio.addEventListener("ended", () => goNext(true));
  audio.addEventListener("play", () => { registerMediaControls(); if ("mediaSession" in navigator) navigator.mediaSession.playbackState = "playing"; updateUI(); });
  audio.addEventListener("playing", registerMediaControls);
  audio.addEventListener("pause", () => { if ("mediaSession" in navigator) navigator.mediaSession.playbackState = "paused"; updateUI(); save(); });
  audio.addEventListener("loadedmetadata", async () => {
    updatePosition();
    const s = byId.get(currentId());
    if (s && !s.duration && isFinite(audio.duration)) { s.duration = audio.duration; DB.putSong(s).catch(() => {}); }
  });
  audio.addEventListener("error", () => {
    if (!audio.src) return;
    const s = byId.get(currentId());
    toast(`Can't play "${s ? s.title : "this song"}" on ${ON_PHONE} — skipping`);
    setTimeout(() => goNext(true), 400);
  });
  let lastSave = 0;
  audio.addEventListener("timeupdate", () => {
    checkSleep();
    updateProgress();
    if (Date.now() - lastSave > 10000) { lastSave = Date.now(); save(); updatePosition(); }
  });

  return {
    currentId, playList, toggle, next: () => goNext(), prev: goPrev, setShuffle, cycleRepeat, setRepeat, playNext, setSleep, restore,
    jump(i) { const p = order.indexOf(i); if (p >= 0) { pos = p; load(true); } },
    get shuffle() { return shuffle; }, get repeat() { return repeat; }, get sleepAt() { return sleepAt; },
    get queue() { return order.map((i) => ({ i, id: ids[i] })); }, get pos() { return pos; },
  };
})();

// ------------------------------------------------------------ colours from album art

function hashTint(str) {
  let h = 0; for (const c of str || "x") h = (h * 31 + c.charCodeAt(0)) >>> 0;
  const hue = h % 360, s = .65, l = .5;
  const f = (n) => { const k = (n + hue / 30) % 12; return Math.round(255 * (l - s * Math.min(l, 1 - l) * Math.max(-1, Math.min(k - 3, 9 - k, 1)))); };
  return [f(0), f(8), f(4)];
}
async function tintFor(id) {
  const url = await artUrl(id);
  const song = byId.get(id);
  if (!url) return hashTint(song ? song.artist + song.album : id);
  try {
    const img = new Image(); img.src = url; await img.decode();
    const c = document.createElement("canvas"); c.width = c.height = 16;
    const x = c.getContext("2d"); x.drawImage(img, 0, 0, 16, 16);
    const d = x.getImageData(0, 0, 16, 16).data;
    let r = 0, g = 0, b = 0, w = 0;
    for (let i = 0; i < d.length; i += 4) {
      const R = d[i], G = d[i + 1], B = d[i + 2], max = Math.max(R, G, B), min = Math.min(R, G, B);
      const sat = max ? (max - min) / max : 0, lum = max / 255;
      const wt = sat * sat * (lum > .18 ? 1 : .05) + .01;
      r += R * wt; g += G * wt; b += B * wt; w += wt;
    }
    r /= w; g /= w; b /= w;
    const m = Math.max(r, g, b, 1), k = Math.min(230 / m, 2.2); // brighten dull colours
    return [Math.round(Math.min(255, r * k)), Math.round(Math.min(255, g * k)), Math.round(Math.min(255, b * k))];
  } catch { return hashTint(id); }
}
async function applyTint(id) {
  const [r, g, b] = await tintFor(id);
  if (Player.currentId() === id) document.documentElement.style.setProperty("--tint", `${r}, ${g}, ${b}`);
}

// ------------------------------------------------------------ player UI

function setArt(el, id, bg) {
  el.style.backgroundImage = ""; el.innerHTML = icon("note");
  if (bg) bg.style.backgroundImage = "";
  if (!id) return;
  artUrl(id).then((u) => {
    if (!u || Player.currentId() !== id) return;
    el.style.backgroundImage = `url("${u}")`; el.innerHTML = "";
    if (bg) bg.style.backgroundImage = `url("${u}")`;
  });
}

let shownId = null;
function updateUI() {
  const id = Player.currentId();
  const s = byId.get(id);
  $("mini").classList.toggle("show", !!s);
  const playing = !audio.paused;
  if (document.body.classList.contains("playing") !== playing || !$("play").firstElementChild) {
    document.body.classList.toggle("playing", playing);
    const playIcon = icon(playing ? "pause" : "play");
    $("miniplay").innerHTML = playIcon; $("play").innerHTML = playIcon;
  }
  if (s && id !== shownId) {
    shownId = id;
    $("minititle").textContent = s.title; $("miniartist").textContent = s.artist;
    $("nptitle").textContent = s.title; $("npartist").textContent = s.artist;
    setArt($("miniart"), id); setArt($("npart"), id, $("npbg"));
    $("npart").classList.remove("swap"); void $("npart").offsetWidth; $("npart").classList.add("swap");
    applyTint(id);
    document.querySelectorAll(".row.current").forEach((r) => r.classList.remove("current"));
    if (currentList.length) {
      const i = currentList.findIndex((x) => x.id === id);
      const row = i >= 0 && document.querySelector(`[data-play="${i}"]`);
      if (row) row.classList.add("current");
    }
  }
  $("shuf").classList.toggle("on", Player.shuffle);
  $("rep").classList.toggle("on", Player.repeat !== "off");
  $("rep").innerHTML = icon(Player.repeat === "one" ? "repeat1" : "repeat");
  const left = Player.sleepAt ? Player.sleepAt - Date.now() : 0;
  $("sleeplabel").textContent = left > 0 ? `Sleep in ${fmt(left / 1000)}` : "Sleep timer";
  updateProgress();
}

let seeking = false;
function updateProgress() {
  const d = audio.duration, t = audio.currentTime;
  const frac = isFinite(d) && d > 0 ? t / d : 0;
  $("miniprog").firstElementChild.style.width = (frac * 100).toFixed(2) + "%";
  if (!seeking) $("seek").value = Math.round(frac * 1000);
  $("seek").style.setProperty("--p", ($("seek").value / 10) + "%");
  $("tcur").textContent = fmt(seeking && isFinite(d) ? ($("seek").value / 1000) * d : t);
  $("tdur").textContent = fmt(d);
  if (Player.sleepAt) {
    const left = Player.sleepAt - Date.now();
    $("sleeplabel").textContent = left > 0 ? `Sleep in ${fmt(left / 1000)}` : "Sleep timer";
  }
}

$("miniplay").onclick = (e) => { e.stopPropagation(); Player.toggle(); };
$("miniprev").onclick = (e) => { e.stopPropagation(); Player.prev(); };
$("mininext").onclick = (e) => { e.stopPropagation(); Player.next(); };
$("miniopen").onclick = () => openSheet("np");
$("npclose").onclick = () => closeSheet("np");
$("play").onclick = () => Player.toggle();
$("prev").onclick = () => Player.prev();
$("next").onclick = () => Player.next();
$("shuf").onclick = () => Player.setShuffle(!Player.shuffle);
$("rep").onclick = () => Player.cycleRepeat();
$("seek").addEventListener("input", () => { seeking = true; updateProgress(); });
$("seek").addEventListener("change", () => {
  if (isFinite(audio.duration)) audio.currentTime = ($("seek").value / 1000) * audio.duration;
  seeking = false;
});
$("sleepbtn").onclick = () => {
  const opts = [[0, "Off"], [15, "15 minutes"], [30, "30 minutes"], [45, "45 minutes"], [60, "1 hour"], [90, "1½ hours"], [120, "2 hours"]];
  dialog(`<h3>Stop music after…</h3><div class="list">${opts.map(([m, l]) => `<div class="opt" data-min="${m}">${l}</div>`).join("")}</div>
    <button class="btn" data-close>Cancel</button>`, (box) => {
    box.querySelectorAll("[data-min]").forEach((el) => el.onclick = () => { Player.setSleep(Number(el.dataset.min)); closeDialog(); });
  });
};
$("npqueue").onclick = () => {
  const q = Player.queue;
  dialog(`<h3>Up next</h3><div class="list">${q.map((e, p) => {
    const s = byId.get(e.id);
    if (!s) return "";
    return `<div class="opt" data-i="${e.i}" style="${p === Player.pos ? "color:var(--accent);font-weight:600" : ""}">
      <div class="meta"><div class="t">${esc(s.title)}</div><div class="s">${esc(s.artist)}</div></div></div>`;
  }).join("")}</div><button class="btn" data-close>Close</button>`, (box) => {
    box.querySelectorAll("[data-i]").forEach((el) => el.onclick = () => { Player.jump(Number(el.dataset.i)); closeDialog(); });
    const cur = box.querySelectorAll("[data-i]")[Player.pos];
    if (cur) cur.scrollIntoView({ block: "center" });
  });
};

// ------------------------------------------------------------ sheets & dialogs

function openSheet(id) { $(id).classList.add("show"); if (id === "sync") renderSyncPanel(); }
function closeSheet(id) { $(id).classList.remove("show"); }
function dialog(html, setup) {
  const box = $("dialogbox");
  box.innerHTML = html;
  box.querySelectorAll("[data-close]").forEach((b) => b.onclick = closeDialog);
  $("dialog").classList.add("show");
  if (setup) setup(box);
}
function closeDialog() { $("dialog").classList.remove("show"); }
$("dialog").addEventListener("click", (e) => { if (e.target.id === "dialog") closeDialog(); });
function alertBox(title, text) { dialog(`<h3>${esc(title)}</h3><p class="muted">${esc(text)}</p><button class="btn primary" data-close>OK</button>`); }

// ------------------------------------------------------------ import songs already on this phone

function startImport() {
  const canUpload = !!(Auth.token() && store.get("folder"));
  const go = (upload) => { closeDialog(); store.set("importUpload", upload); const inp = $("importfile"); inp.value = ""; inp.dataset.upload = upload ? "1" : ""; inp.click(); };
  dialog(`<h3>Import songs from ${ON_PHONE}</h3>
    <p class="muted">Pick music files from your phone (Files, Downloads, etc). You can select many at once.
    They're copied into Drive Music so they play offline.</p>
    ${canUpload ? `<label class="toggle" style="margin:6px 0 4px"><div><b>Also add them to the shared Drive folder</b>
      <div class="muted">So they sync to your other devices, and friends you share playlists with get them too. Only works if you can add files to that folder.</div></div>
      <input type="checkbox" class="switch" id="impup" ${store.get("importUpload", false) ? "checked" : ""}></label>` : ""}
    <button class="btn primary" id="impgo">Choose songs</button><button class="btn" data-close>Cancel</button>`, () => {
    $("impgo").onclick = () => go(!!($("impup") && $("impup").checked));
  });
}

async function uploadToDrive(file, folderId, mime) {
  const tok = Auth.token();
  if (!tok) throw new AuthError("Signed out");
  const meta = { name: file.name, parents: [folderId], mimeType: mime };
  // Resumable upload (works for big files); falls back to a single request if the browser hides the upload address.
  const start = await fetch("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&supportsAllDrives=true&fields=id,md5Checksum", {
    method: "POST", headers: { Authorization: "Bearer " + tok, "Content-Type": "application/json; charset=UTF-8", "X-Upload-Content-Type": mime },
    body: JSON.stringify(meta),
  });
  if (start.status === 401) { store.del("token"); throw new AuthError("Sign-in expired"); }
  if (!start.ok) throw new Error(`Drive upload error ${start.status}: ${(await start.text()).slice(0, 160)}`);
  const loc = start.headers.get("Location");
  let res;
  if (loc) {
    res = await fetch(loc, { method: "PUT", headers: { "Content-Type": mime }, body: file });
  } else {
    const boundary = "dm" + Math.random().toString(36).slice(2);
    const body = new Blob([
      `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${JSON.stringify(meta)}\r\n--${boundary}\r\nContent-Type: ${mime}\r\n\r\n`,
      file, `\r\n--${boundary}--`,
    ]);
    res = await fetch("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&supportsAllDrives=true&fields=id,md5Checksum", {
      method: "POST", headers: { Authorization: "Bearer " + tok, "Content-Type": `multipart/related; boundary=${boundary}` }, body,
    });
  }
  if (!res.ok) throw new Error(`Drive upload error ${res.status}: ${(await res.text()).slice(0, 160)}`);
  return res.json();
}

$("importfile").addEventListener("change", async (e) => {
  const files = [...e.target.files].filter((f) => (f.type || "").startsWith("audio/") || AUDIO_EXT[ext(f.name)]);
  if (!files.length) { if (e.target.files.length) toast("Those files aren't music files"); return; }
  const upload = e.target.dataset.upload === "1";
  const folder = store.get("folder");
  try { await navigator.storage?.persist?.(); } catch {}
  const existing = new Map((await DB.songs()).map((s) => [s.id, s]));
  let added = 0, skipped = 0, uploaded = 0, failed = 0;
  syncing = true;
  for (let i = 0; i < files.length; i++) {
    const f = files[i];
    setSyncStatus(`Importing ${i + 1} of ${files.length}: ${f.name}`, i / files.length);
    try {
      const mime = AUDIO_EXT[ext(f.name)] || f.type || "audio/mpeg";
      let id = `local:${f.name}:${f.size}`;
      let local = true, md5 = null;
      if ([...existing.values()].some((s) => s.id === id || (s.name === f.name && s.size === f.size))) { skipped++; continue; }
      if (upload && folder) {
        try {
          const r = await uploadToDrive(f, folder.id, mime);
          id = r.id; md5 = r.md5Checksum || null; local = false; uploaded++;
        } catch (err) {
          log(`Couldn't upload "${f.name}" to Drive (kept on ${ON_PHONE} only): ${err.message}`);
        }
      }
      const buf = await f.arrayBuffer();
      const tags = await readTags(new Blob([buf], { type: mime }));
      const art = tags.picture ? await shrinkArt(tags.picture) : null;
      await DB.putAudio(id, buf);
      if (art) await DB.putArt(id, art);
      const fromName = fromFileName(f.name);
      await DB.putSong({
        id, name: f.name, relDir: local ? "Imported/" : "", md5, size: f.size, mime,
        title: (tags.title || "").trim() || fromName?.title || f.name.replace(/\.[^.]+$/, ""),
        artist: (tags.artist || "").trim() || fromName?.artist || "Unknown artist",
        album: (tags.album || "").trim() || (local ? "Imported" : "Unknown album"),
        genre: (typeof tags.genre === "string" ? tags.genre.trim() : "") || "Unknown genre",
        hasArt: !!art, duration: 0, addedAt: Date.now(), local,
        pendingRemoval: false, keptLocal: false, excluded: false,
      });
      existing.set(id, { id, name: f.name, size: f.size });
      added++;
      if (added % 10 === 0) await loadLibrary();
    } catch (err) {
      failed++;
      log(`Couldn't import "${f.name}": ${err.message}`);
      if (/QuotaExceeded|out of space|aborted/i.test(err.message)) { log("Phone storage is full — stopping."); break; }
    }
  }
  syncing = false;
  setSyncStatus("", null);
  await loadLibrary();
  const parts = [`${plural(added)} imported`];
  if (uploaded) parts.push(`${uploaded} added to Drive`);
  if (skipped) parts.push(`${skipped} already here`);
  if (failed) parts.push(`${failed} failed`);
  log("Import: " + parts.join(", "));
  toast(parts.join(" · "));
});

// ------------------------------------------------------------ sync

let syncing = false;

async function renderSyncPanel() {
  const signed = !!Auth.token();
  const was = !!store.get("signedIn");
  $("acct").textContent = signed ? "Google Drive: connected ✓" : was ? "Google Drive: sign in again to sync" : "Google Drive: not signed in";
  $("signin").textContent = signed ? "Switch Google account" : "Sign in with Google";
  const folder = store.get("folder");
  $("folderlabel").textContent = "Folder: " + (folder ? folder.name : "none chosen yet");
  const last = store.get("lastSync");
  $("lastsync").textContent = last ? `Last sync ${new Date(last.at).toLocaleString()} — ${last.summary}` : "Not synced yet";
  $("syncnow").disabled = syncing;
  $("syncnow").textContent = syncing ? "Syncing…" : "Sync now";
  const all = await DB.songs().catch(() => []);
  const pending = all.filter((s) => s.pendingRemoval);
  $("review").style.display = pending.length ? "block" : "none";
  $("review").textContent = `Review ${pending.length} song${pending.length === 1 ? "" : "s"} removed from Drive`;
  $("log").textContent = store.get("log", []).slice().reverse().join("\n") || "Nothing yet.";
  if (navigator.storage?.estimate) {
    const e = await navigator.storage.estimate();
    const mb = (b) => (b / 1048576 >= 1024 ? (b / 1073741824).toFixed(1) + " GB" : Math.round(b / 1048576) + " MB");
    $("storage").textContent = `${songs.length} songs · using ${mb(e.usage || 0)}` + (e.quota ? ` of about ${mb(e.quota)} available to the app` : "");
  }
}

$("openSync").onclick = () => openSheet("sync");
$("syncclose").onclick = () => closeSheet("sync");
$("signin").onclick = () => Auth.signIn("pick");
$("pickfolder").onclick = () => (Auth.token() ? pickFolder() : Auth.signIn("pick"));
$("syncnow").onclick = () => runSync();
$("review").onclick = () => reviewRemovals();


async function pickFolder(folderId = null, trail = []) {
  try {
    let html;
    if (!folderId) {
      const [mine, shared] = await Promise.all([listChildren("root", true), listShared()]);
      const rows = (list, label) => list.length
        ? `<div class="muted" style="padding:10px 18px 4px">${label}</div>` +
          list.map((f) => `<div class="opt" data-id="${esc(f.id)}" data-name="${esc(f.name)}">${icon("folder")}<span class="t">${esc(f.name)}</span></div>`).join("")
        : "";
      html = `<h3>Choose the music folder</h3><div class="list">${rows(shared, "Shared with me") + rows(mine, "My Drive") ||
        '<p class="muted" style="padding:0 18px">No folders found. Ask for the music folder to be shared with this Google account.</p>'}</div>
        <button class="btn" data-close>Cancel</button>`;
    } else {
      const subs = await listChildren(folderId, true);
      const path = trail.map((t) => t.name).join(" / ");
      html = `<h3 class="t">${esc(path)}</h3><div class="list">${subs.map((f) =>
        `<div class="opt" data-id="${esc(f.id)}" data-name="${esc(f.name)}">${icon("folder")}<span class="t">${esc(f.name)}</span></div>`).join("") ||
        '<p class="muted" style="padding:0 18px">No subfolders here.</p>'}</div>
        <button class="btn primary" id="usefolder">Sync this folder</button>
        <button class="btn" id="folderback">Back</button>`;
    }
    dialog(html, (box) => {
      box.querySelectorAll("[data-id]").forEach((el) => el.onclick = () =>
        pickFolder(el.dataset.id, [...trail, { id: el.dataset.id, name: el.dataset.name }]));
      if ($("usefolder")) $("usefolder").onclick = () => {
        store.set("folder", { id: folderId, name: trail.map((t) => t.name).join(" / ") });
        log("Syncing folder: " + trail.map((t) => t.name).join(" / "));
        closeDialog(); renderSyncPanel(); runSync();
      };
      if ($("folderback")) $("folderback").onclick = () => {
        const up = trail.slice(0, -1);
        pickFolder(up.length ? up[up.length - 1].id : null, up);
      };
    });
  } catch (e) {
    if (e instanceof AuthError) Auth.signIn("pick"); else alertBox("Couldn't load folders", e.message);
  }
}

function setSyncStatus(text, frac) {
  $("syncstatus").textContent = text || "";
  $("syncprog").style.display = frac == null ? "none" : "block";
  if (frac != null) $("syncprog").firstElementChild.style.width = Math.round(frac * 100) + "%";
  const banner = $("syncbanner");
  banner.innerHTML = text ? `<div>${esc(text)}</div>${frac != null ? `<div class="bprog"><div style="width:${Math.round(frac * 100)}%"></div></div>` : ""}` : "";
  banner.classList.toggle("show", !!text);
}

/** Drive song IDs used by any playlist (yours, auto-added, or friends' shared ones) that aren't on this phone yet. */
function missingPlaylistSongs() {
  const want = new Set();
  for (const p of Playlists.all()) for (const id of p.ids) if (!String(id).startsWith("local:")) want.add(id);
  for (const f of Share.friends()) for (const sp of f.playlists) for (const id of sp.songs) want.add(id);
  return [...want].filter((id) => !byId.has(id));
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** Download one song with retries (bad signal, Google hiccups). Saves it the moment it's done. */
async function downloadSong(r) {
  let lastErr;
  for (let attempt = 0; attempt < 4; attempt++) {
    if (attempt) await sleep(1500 * 2 ** (attempt - 1));
    try {
      if (Auth.minutesLeft() < 1.5) throw new AuthError("Sign-in about to expire");
      const res = await drive(`${FILES}/${encodeURIComponent(r.id)}?alt=media&supportsAllDrives=true`, true);
      const buf = await res.arrayBuffer();
      if (r.size && buf.byteLength < Number(r.size) * 0.98) throw new Error("download was cut off");
      const mime = AUDIO_EXT[ext(r.name)] || (r.mimeType?.startsWith("audio/") ? r.mimeType : "audio/mpeg");
      const tags = await readTags(new Blob([buf], { type: mime }));
      const art = tags.picture ? await shrinkArt(tags.picture) : null;
      await DB.putAudio(r.id, buf);
      if (art) await DB.putArt(r.id, art); else await DB.delArt(r.id).catch(() => {});
      const folderName = r.relDir.replace(/\/$/, "").split("/").pop();
      const fromName = fromFileName(r.name);
      await DB.putSong({
        id: r.id, name: r.name, relDir: r.relDir, md5: r.md5Checksum || null, size: Number(r.size || 0), mime,
        title: (tags.title || "").trim() || fromName?.title || r.name.replace(/\.[^.]+$/, ""),
        artist: (tags.artist || "").trim() || fromName?.artist || "Unknown artist",
        album: (tags.album || "").trim() || folderName || "Unknown album",
        genre: (typeof tags.genre === "string" ? tags.genre.trim() : "") || "Unknown genre",
        hasArt: !!art, duration: 0, addedAt: Date.now(),
        pendingRemoval: false, keptLocal: false, excluded: false,
      });
      artUrls.delete(r.id);
      return;
    } catch (e) {
      if (e instanceof AuthError) throw e;
      lastErr = e;
      if (/QuotaExceeded|out of space|aborted/i.test(e.message || "")) throw e; // storage full: no point retrying
      if (/error 40[34]/.test(e.message || "")) break; // no access / gone: retrying won't help
    }
  }
  throw lastErr;
}

let syncWanted = false; // a sync got cut off and should continue when the app is back on screen

/**
 * Brings this phone in line with the Drive folder: downloads every missing song (songs in playlists first,
 * 3 at a time, with retries), handles renames and removals, then syncs shared playlists.
 * Safe to stop at any point — finished songs are saved and the next run continues where it left off.
 */
async function runSync(opts = {}) {
  if (syncing) return;
  const folder = store.get("folder");
  if (!folder) { openSheet("sync"); return Auth.token() ? pickFolder() : Auth.signIn("pick"); }
  if (!navigator.onLine) { if (!opts.quiet) toast("No internet connection"); syncWanted = true; return; }
  if (Auth.minutesLeft() < 3) {
    if (Auth.silentRenew("sync")) return;   // quick bounce through Google, then this runs again
    if (!opts.quiet) Auth.signIn("sync");   // Google wants a tap
    return;
  }

  syncing = true;
  syncWanted = false;
  renderSyncPanel();
  let wakeLock = null;
  try { wakeLock = await navigator.wakeLock?.request("screen"); } catch {}
  try { await navigator.storage?.persist?.(); } catch {}

  let downloaded = 0, moved = 0, newlyRemoved = 0, total = 0, remoteCount = 0;
  const failedNames = [];
  let needsAuth = false, storageFull = false;
  try {
    setSyncStatus("Checking Google Drive…", 0);
    const remote = await listSongsRecursive(folder.id);
    remoteCount = remote.length;
    const remoteIds = new Set(remote.map((r) => r.id));
    const local = new Map((await DB.songs()).map((s) => [s.id, s]));
    const todo = [];

    for (const r of remote) {
      const l = local.get(r.id);
      if (!l) { todo.push(r); continue; }
      let changed = false;
      if (l.pendingRemoval || l.keptLocal) { l.pendingRemoval = false; l.keptLocal = false; changed = true; }
      if (l.excluded) { if (changed) await DB.putSong(l); continue; }
      if (r.md5Checksum && l.md5 && r.md5Checksum !== l.md5) { todo.push(r); continue; }
      if (l.relDir !== r.relDir || l.name !== r.name) {
        const oldDefaultTitle = l.name.replace(/\.[^.]+$/, "");
        if (l.title === oldDefaultTitle) l.title = r.name.replace(/\.[^.]+$/, "");
        l.relDir = r.relDir; l.name = r.name; changed = true; moved++;
      }
      if (changed) await DB.putSong(l);
    }
    for (const l of local.values()) {
      if (!remoteIds.has(l.id) && !l.local && !l.pendingRemoval && !l.keptLocal && !l.excluded) {
        l.pendingRemoval = true; newlyRemoved++; await DB.putSong(l);
      }
    }

    // Songs in playlists (including friends' shared ones) first, then everything else, newest names last.
    const wanted = new Set(missingPlaylistSongs());
    todo.sort((a, b) => (wanted.has(b.id) ? 1 : 0) - (wanted.has(a.id) ? 1 : 0));
    total = todo.length;

    let next = 0, finished = 0;
    const show = (name) => setSyncStatus(
      total ? `Downloading ${Math.min(finished + 1, total)} of ${total}${name ? ": " + name : ""} — keep Drive Music open` : "Checking…",
      total ? finished / total : 0);
    const worker = async () => {
      while (next < todo.length && !needsAuth && !storageFull) {
        const r = todo[next++];
        show(r.name);
        try {
          await downloadSong(r);
          downloaded++;
          if (downloaded % 8 === 0) await loadLibrary(); // songs appear as they arrive
        } catch (e) {
          if (e instanceof AuthError) { needsAuth = true; break; }
          if (/QuotaExceeded|out of space|aborted/i.test(e.message || "")) { storageFull = true; break; }
          failedNames.push(r.name);
          log(`Couldn't download "${r.name}": ${e.message}`);
        }
        finished++;
        show();
      }
    };
    if (todo.length) await Promise.all([worker(), worker(), worker()]);

    if (needsAuth) throw new AuthError("Sign-in expired");
    if (storageFull) log(`${ON_PHONE[0].toUpperCase() + ON_PHONE.slice(1)} is out of storage space — stopped downloading. Free up space, then sync again.`);

    try { await Share.run(); } catch (e) { if (e instanceof AuthError) throw e; }
    await loadLibrary();

    // Friends' playlists may point at songs we haven't got yet (e.g. just added) — fetch those too.
    const stillMissing = missingPlaylistSongs().filter((id) => remoteIds.has(id));
    if (stillMissing.length && !opts.second) {
      syncing = false;
      return await runSync({ ...opts, second: true });
    }

    const pending = (await DB.songs()).filter((s) => s.pendingRemoval).length;
    const parts = [`${downloaded} downloaded`];
    if (moved) parts.push(`${moved} moved/renamed`);
    if (failedNames.length) parts.push(`${failedNames.length} failed (will retry next sync)`);
    if (pending) parts.push(`${pending} waiting for your OK to delete`);
    const summary = parts.join(", ") + ` · ${remoteCount} songs in the Drive folder · ${songs.length} on ${ON_PHONE}`;
    store.set("lastSync", { at: Date.now(), summary });
    log("Sync: " + summary);
    if (downloaded) toast(`${downloaded} new song${downloaded === 1 ? "" : "s"} added`);
    else if (!opts.quiet) toast("Everything's up to date");
    if (newlyRemoved) setTimeout(reviewRemovals, 600);
  } catch (e) {
    if (e instanceof AuthError) {
      syncWanted = true;
      log(`Sign-in renewed mid-sync (${downloaded} of ${total} done so far; continuing).`);
      syncing = false;
      if (!Auth.silentRenew("sync") && !opts.quiet) toast("Tap ⟳ → Sync now to finish downloading");
    } else {
      syncWanted = true;
      log("Sync stopped: " + e.message + " — it will continue next time.");
      if (!opts.quiet) toast("Sync paused — it will continue automatically");
    }
  } finally {
    syncing = false;
    try { await wakeLock?.release(); } catch {}
    setSyncStatus("", null);
    await loadLibrary();
    renderSyncPanel();
    if ($("share").classList.contains("show")) drawSharing();
  }
}

async function reviewRemovals() {
  const pending = (await DB.songs()).filter((s) => s.pendingRemoval);
  if (!pending.length) return renderSyncPanel();
  dialog(`<h3>Removed from the Drive folder. Delete from ${ON_PHONE} too?</h3>
    <div class="list">${pending.map((s) => `<label class="opt"><input type="checkbox" checked data-id="${esc(s.id)}">
      <div class="meta"><div class="t">${esc(s.title)}</div><div class="s">${esc(s.artist)}</div></div></label>`).join("")}</div>
    <button class="btn danger" id="delchecked">Delete checked</button>
    <button class="btn" id="keepall">Keep all</button>
    <button class="btn" data-close>Decide later</button>`, (box) => {
    const apply = async (deleteChecked) => {
      let del = 0, kept = 0;
      for (const cb of box.querySelectorAll("input[data-id]")) {
        const s = pending.find((p) => p.id === cb.dataset.id);
        if (deleteChecked && cb.checked) {
          await DB.delAudio(s.id); await DB.delArt(s.id); await DB.delSong(s.id); del++;
        } else {
          s.pendingRemoval = false; s.keptLocal = true; await DB.putSong(s); kept++;
        }
      }
      log(`Review: deleted ${del}, kept ${kept}`);
      closeDialog(); await loadLibrary(); renderSyncPanel();
    };
    $("delchecked").onclick = () => apply(true);
    $("keepall").onclick = () => apply(false);
  });
}

// ------------------------------------------------------------ start up

(async function start() {
  if ("serviceWorker" in navigator) navigator.serviceWorker.register("sw.js").catch(() => {});
  document.querySelectorAll("[data-onphone]").forEach((el) => { el.textContent = "On " + ON_PHONE; });
  const after = Auth.handleRedirect();
  await loadLibrary();
  Player.restore();
  updateUI();
  showInstallTip();

  if (after === "pick") { openSheet("sync"); pickFolder(); }
  else if (after === "sharing") { openSharing(); runSync({ quiet: true }); }
  else if (after === "sync") { runSync({ quiet: true }); }
  else autoSync();
})();

/** Every time the app opens or comes back on screen: download anything new (quietly). */
function autoSync() {
  if (syncing || !store.get("folder") || !navigator.onLine) return;
  const last = store.get("lastSync");
  const due = syncWanted || !last || Date.now() - last.at > 10 * 60 * 1000 || missingPlaylistSongs().length > 0;
  if (!due) return;
  if (Auth.minutesLeft() >= 3) runSync({ quiet: true });
  else Auth.silentRenew("sync");
}
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") setTimeout(autoSync, 800); });
window.addEventListener("online", () => setTimeout(autoSync, 1500));
audio.addEventListener("pause", () => {
  const want = store.get("renewWhenPaused");
  if (want) { store.del("renewWhenPaused"); setTimeout(() => { if (audio.paused) Auth.silentRenew(want); }, 4000); }
});

/** On iPhone, the app only gets full storage and screen-off playback when it's opened from the Home Screen. */
function showInstallTip() {
  const ios = DEVICE === "iPhone";
  const standalone = navigator.standalone || matchMedia("(display-mode: standalone)").matches;
  if (!ios || standalone || store.get("installTipShown")) return;
  store.set("installTipShown", true);
  alertBox("Add Drive Music to your Home Screen",
    "For music with the screen off, earbud controls, and enough storage for your whole library: tap Share (the square with the arrow) → Add to Home Screen, then open Drive Music from the new icon.");
}
