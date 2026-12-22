const I18N = {
  en: {
    loginSubtitle: 'Sign in with your self-hosted API key to sync & listen.',
    apiKeyPlaceholder: 'PODDE_API_KEY',
    signIn: 'Sign In',
    invalidKey: 'Invalid API key',
    navListen: 'Listen',
    navQueue: 'Up Next',
    navPodcasts: 'Podcasts',
    addPodcast: '+ Add Podcast',
    settings: 'Settings',
    notes: 'Notes',
    newReleases: 'New Releases',
    inProgress: 'In Progress',
    allCaughtUp: 'All caught up',
    nothingInProgress: 'Nothing in progress',
    queueEmpty: 'Up Next is empty',
    libraryEmpty: 'Your library is quiet',
    play: 'Play',
    pause: 'Pause',
    resume: 'Resume',
    playNext: 'Play Next',
    markPlayed: 'Mark Played',
    markUnplayed: 'Mark Unplayed',
    markAllPlayed: 'Mark all played',
    markOlderPlayed: 'Mark older played',
    archive: 'Archive',
    subscribe: 'Subscribe',
    subscribed: 'Subscribed',
    unsubscribe: 'Unsubscribe',
    searchPlaceholder: 'Search podcasts or paste RSS URL...',
    all: 'All',
    unplayed: 'Unplayed',
    today: 'Today',
    yesterday: 'Yesterday',
    left: 'left',
    language: 'Language',
    theme: 'Theme',
    system: 'System',
    light: 'Light',
    dark: 'Dark',
    accent: 'Accent Palette',
    opmlBackup: 'Library & Migration (OPML)',
    importOpml: 'Import OPML',
    exportOpml: 'Export OPML',
    markAllGlobal: 'Mark all episodes as played',
    androidSync: 'Android App Sync',
    serverUrlLabel: 'Server URL (paste in Podde Android → Settings → Sync):',
    signOut: 'Sign Out',
    noNotes: 'No show notes available for this episode.',
    refreshed: 'Feeds refreshed',
    addedToQueue: 'Added to Up Next',
    markedPlayed: 'Marked as played',
    clearQueue: 'Clear queue',
  },
  sv: {
    loginSubtitle: 'Logga in med din self-hosted API-nyckel för att synka och lyssna.',
    apiKeyPlaceholder: 'PODDE_API_KEY',
    signIn: 'Logga in',
    invalidKey: 'Ogiltig API-nyckel',
    navListen: 'Lyssna',
    navQueue: 'På tur',
    navPodcasts: 'Poddar',
    addPodcast: '+ Lägg till podd',
    settings: 'Inställningar',
    notes: 'Anteckningar',
    newReleases: 'Nya avsnitt',
    inProgress: 'Påbörjade',
    allCaughtUp: 'Helt ikapp',
    nothingInProgress: 'Inget påbörjat',
    queueEmpty: 'Spelkön är tom',
    libraryEmpty: 'Ditt bibliotek är tomt',
    play: 'Spela',
    pause: 'Pausa',
    resume: 'Fortsätt',
    playNext: 'Spela nästa',
    markPlayed: 'Markera lyssnad',
    markUnplayed: 'Markera olyssnad',
    markAllPlayed: 'Markera alla lyssnade',
    markOlderPlayed: 'Markera äldre lyssnade',
    archive: 'Arkivera',
    subscribe: 'Prenumerera',
    subscribed: 'Prenumererar',
    unsubscribe: 'Avsluta prenumeration',
    searchPlaceholder: 'Sök poddar eller klistra in RSS-länk...',
    all: 'Alla',
    unplayed: 'Olyssnade',
    today: 'Idag',
    yesterday: 'Igår',
    left: 'kvar',
    language: 'Språk',
    theme: 'Tema',
    system: 'System',
    light: 'Ljust',
    dark: 'Mörkt',
    accent: 'Accentpalett',
    opmlBackup: 'Bibliotek & migrering (OPML)',
    importOpml: 'Importera OPML',
    exportOpml: 'Exportera OPML',
    markAllGlobal: 'Markera alla avsnitt som lyssnade',
    androidSync: 'Synk med Android-appen',
    serverUrlLabel: 'Server-URL (klistra in i Podde Android → Inställningar → Synk):',
    signOut: 'Logga ut',
    noNotes: 'Ingen avsnittsbeskrivning tillgänglig.',
    refreshed: 'Flöden uppdaterade',
    addedToQueue: 'Tillagd i På tur',
    markedPlayed: 'Markerad som lyssnad',
    clearQueue: 'Rensa spelkön',
  },
};

const state = {
  lang: localStorage.getItem('podde_lang') || (navigator.language?.startsWith('sv') ? 'sv' : 'en'),
  theme: localStorage.getItem('podde_theme') || 'system',
  accent: localStorage.getItem('podde_accent') || 'terracotta',
  tab: 'listen',
  listenSubTab: 'new',
  detailFeedUrl: null,
  detailFilter: 'all',
  podcasts: [],
  newReleases: [],
  inProgress: [],
  queue: { items: [], episodes: [] },
  currentEpisode: null,
  speed: parseFloat(localStorage.getItem('podde_speed') || '1.0'),
  lastSyncedPosSec: -1,
};

const SPEEDS = [0.8, 1.0, 1.2, 1.5, 1.75, 2.0, 2.5];
const $ = (id) => document.getElementById(id);
const audio = $('audio-el');

function t(key) {
  return (I18N[state.lang] && I18N[state.lang][key]) || I18N.en[key] || key;
}

function applyAppearance() {
  const prefersDark = window.matchMedia('(prefers-color-scheme: dark)').matches;
  const resolvedTheme = state.theme === 'system' ? (prefersDark ? 'dark' : 'light') : state.theme;
  document.documentElement.dataset.theme = resolvedTheme;
  document.documentElement.dataset.accent = state.accent;
  document.documentElement.lang = state.lang;

  document.querySelectorAll('[data-i18n]').forEach((el) => {
    el.textContent = t(el.dataset.i18n);
  });
  document.querySelectorAll('[data-i18n-placeholder]').forEach((el) => {
    el.placeholder = t(el.dataset.i18nPlaceholder);
  });
}

function showToast(msg) {
  const el = $('toast');
  el.textContent = msg;
  el.classList.remove('hidden');
  clearTimeout(showToast._timer);
  showToast._timer = setTimeout(() => el.classList.add('hidden'), 2400);
}

async function api(path, opts = {}) {
  const res = await fetch(path, {
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json', ...(opts.headers || {}) },
    ...opts,
  });
  if (res.status === 401) {
    showLogin();
    throw new Error('unauthorized');
  }
  if (!res.ok) {
    const err = await res.json().catch(() => ({ error: res.statusText }));
    throw new Error(err.error || res.statusText);
  }
  if (res.headers.get('content-type')?.includes('application/json')) {
    return res.json();
  }
  return res.text();
}

function fmtDuration(ms) {
  if (!ms || ms <= 0) return '';
  const mins = Math.max(1, Math.floor(ms / 60000));
  const h = Math.floor(mins / 60);
  const m = mins % 60;
  return h > 0 ? (m > 0 ? `${h}h ${m}m` : `${h}h`) : `${m}m`;
}

function fmtTimestamp(sec) {
  const s = Math.max(0, Math.floor(sec || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const rem = s % 60;
  return h > 0
    ? `${h}:${String(m).padStart(2, '0')}:${String(rem).padStart(2, '0')}`
    : `${m}:${String(rem).padStart(2, '0')}`;
}

function fmtDate(epochMs) {
  if (!epochMs) return '';
  const diffDays = Math.floor((Date.now() - epochMs) / 86400000);
  if (diffDays === 0) return t('today');
  if (diffDays === 1) return t('yesterday');
  return new Date(epochMs).toLocaleDateString(state.lang === 'sv' ? 'sv-SE' : 'en-US', {
    month: 'short',
    day: 'numeric',
  });
}

function esc(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function safeArtUrl(raw) {
  const s = String(raw || '').trim();
  if (/^https?:\/\//i.test(s) || s.startsWith('/')) return s;
  return '/icon.png';
}

function stripHtml(html) {
  if (!html) return '';
  // Parse inside an inert DOMParser document so inline event handlers (<img onerror=...>) never execute
  const doc = new DOMParser().parseFromString(String(html), 'text/html');
  return (doc.body?.textContent || '').trim();
}

function showLogin() {
  $('app-shell').classList.add('hidden');
  $('login-view').classList.remove('hidden');
}

function showApp() {
  $('login-view').classList.add('hidden');
  $('app-shell').classList.remove('hidden');
}

async function loadAllData() {
  const [podcasts, newReleases, inProgress, queue] = await Promise.all([
    api('/api/v1/podcasts'),
    api('/api/v1/playlists/new-releases?days=14'),
    api('/api/v1/playlists/in-progress'),
    api('/api/v1/queue'),
  ]);
  state.podcasts = podcasts || [];
  state.newReleases = newReleases || [];
  state.inProgress = inProgress || [];
  state.queue = queue || { items: [], episodes: [] };
  render();
}

function setTab(tab) {
  state.tab = tab;
  state.detailFeedUrl = null;
  document.querySelectorAll('.nav-item, .mobile-nav-item').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.tab === tab);
  });
  render();
}

function render() {
  applyAppearance();
  const backBtn = $('btn-back');
  const titleEl = $('page-title');

  if (state.detailFeedUrl) {
    backBtn.classList.remove('hidden');
    const pod = state.podcasts.find((p) => p.feedUrl === state.detailFeedUrl);
    titleEl.textContent = pod?.title || t('navPodcasts');
    renderPodcastDetail(pod);
    return;
  }

  backBtn.classList.add('hidden');
  if (state.tab === 'listen') {
    titleEl.textContent = t('navListen');
    renderListen();
  } else if (state.tab === 'queue') {
    titleEl.textContent = t('navQueue');
    renderQueue();
  } else {
    titleEl.textContent = t('navPodcasts');
    renderPodcasts();
  }
}

function renderListen() {
  const container = $('view-container');
  const list = state.listenSubTab === 'new' ? state.newReleases : state.inProgress;

  container.innerHTML = `
    <div class="segmented">
      <button class="seg-btn ${state.listenSubTab === 'new' ? 'active' : ''}" id="seg-new">
        ${esc(t('newReleases'))} (${state.newReleases.length})
      </button>
      <button class="seg-btn ${state.listenSubTab === 'progress' ? 'active' : ''}" id="seg-progress">
        ${esc(t('inProgress'))} (${state.inProgress.length})
      </button>
    </div>
    <div id="listen-list" class="episode-list"></div>
  `;

  $('seg-new').onclick = () => { state.listenSubTab = 'new'; render(); };
  $('seg-progress').onclick = () => { state.listenSubTab = 'progress'; render(); };

  const listEl = $('listen-list');
  if (!list.length) {
    listEl.innerHTML = `<div class="empty-state"><h3>${esc(
      state.listenSubTab === 'new' ? t('allCaughtUp') : t('nothingInProgress')
    )}</h3></div>`;
    return;
  }

  list.forEach((ep) => listEl.appendChild(createEpisodeCard(ep)));
}

function createEpisodeCard(ep, { showPodcastTitle = true, showOlderAction = false } = {}) {
  const isCurrent = state.currentEpisode && state.currentEpisode.feedUrl === ep.feedUrl && state.currentEpisode.guid === ep.guid;
  const isPlayingNow = isCurrent && !audio.paused;
  const pct = ep.durationMs > 0 ? Math.min(100, Math.round((ep.playbackPositionMs / ep.durationMs) * 100)) : 0;
  const remMs = ep.durationMs > 0 ? Math.max(0, ep.durationMs - ep.playbackPositionMs) : 0;
  const durLabel = ep.playbackPositionMs >= 5000 && remMs > 0
    ? `${fmtDuration(remMs)} ${t('left')}`
    : fmtDuration(ep.durationMs);

  const card = document.createElement('div');
  card.className = `episode-card${isPlayingNow ? ' playing' : ''}`;
  card.innerHTML = `
    <div class="episode-row">
      <img class="ep-art" src="${esc(safeArtUrl(ep.artworkUrl))}" alt="" loading="lazy" />
      <div class="ep-info">
        ${showPodcastTitle ? `<div class="ep-show">${esc(ep.podcastTitle)}</div>` : ''}
        <div class="ep-title">${esc(ep.title)}</div>
        <div class="ep-meta">${[fmtDate(ep.publishedAt), durLabel].filter(Boolean).join(' · ')}</div>
      </div>
    </div>
    ${ep.playbackPositionMs >= 5000 && ep.durationMs > 0 ? `<div class="progress-track"><div class="progress-fill" style="width:${pct}%"></div></div>` : ''}
    <div class="ep-actions">
      <button class="btn btn-tonal btn-sm" data-act="play">${isPlayingNow ? `⏸ ${t('pause')}` : (ep.playbackPositionMs >= 5000 ? `▶ ${t('resume')}` : `▶ ${t('play')}`)}</button>
      <button class="btn btn-ghost btn-sm" data-act="queue">+ ${esc(t('playNext'))}</button>
      <button class="btn btn-ghost btn-sm" data-act="done">${ep.isCompleted ? esc(t('markUnplayed')) : esc(t('markPlayed'))}</button>
      ${showOlderAction ? `<button class="btn btn-ghost btn-sm" data-act="older">${esc(t('markOlderPlayed'))}</button>` : ''}
      ${showPodcastTitle ? `<button class="btn btn-ghost btn-sm" data-act="archive">${esc(t('archive'))}</button>` : ''}
    </div>
  `;

  card.querySelector('[data-act="play"]').onclick = () => playEpisode(ep);
  card.querySelector('[data-act="queue"]').onclick = () => addToQueueFront(ep);
  card.querySelector('[data-act="done"]').onclick = () => toggleCompleted(ep);
  const olderBtn = card.querySelector('[data-act="older"]');
  if (olderBtn) {
    olderBtn.onclick = async () => {
      await api('/api/v1/episodes/mark-all-played', {
        method: 'POST',
        body: JSON.stringify({ feedUrl: ep.feedUrl, upToPublishedAt: ep.publishedAt }),
      });
      showToast(t('markedPlayed'));
      await loadAllData();
    };
  }
  const archBtn = card.querySelector('[data-act="archive"]');
  if (archBtn) {
    archBtn.onclick = async () => {
      await saveEpisodeState(ep, { isArchived: true });
      await loadAllData();
    };
  }
  return card;
}

function renderQueue() {
  const container = $('view-container');
  const eps = state.queue.episodes || [];
  if (!eps.length) {
    container.innerHTML = `<div class="empty-state"><h3>${esc(t('queueEmpty'))}</h3></div>`;
    return;
  }

  const rawRem = eps.reduce((sum, ep) => sum + Math.max(0, (ep.durationMs || 0) - (ep.playbackPositionMs || 0)), 0);
  const adjRem = Math.round(rawRem / state.speed);

  container.innerHTML = `
    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;">
      <span class="ep-show">${eps.length} · ${fmtDuration(adjRem)} ${esc(t('left'))}</span>
      <button id="btn-clear-queue" class="btn btn-danger btn-sm">${esc(t('clearQueue'))}</button>
    </div>
    <div id="queue-list" class="episode-list"></div>
  `;
  $('btn-clear-queue').onclick = async () => {
    await saveQueue([]);
    await loadAllData();
  };

  const listEl = $('queue-list');
  eps.forEach((ep, idx) => {
    const card = document.createElement('div');
    card.className = 'episode-card';
    card.innerHTML = `
      <div class="episode-row">
        <img class="ep-art" src="${esc(safeArtUrl(ep.artworkUrl))}" alt="" />
        <div class="ep-info">
          <div class="ep-show">${esc(ep.podcastTitle)}</div>
          <div class="ep-title">${esc(ep.title)}</div>
          <div class="ep-meta">${fmtDuration(Math.max(0, (ep.durationMs || 0) - (ep.playbackPositionMs || 0)))}</div>
        </div>
        <div style="display:flex;gap:6px;">
          <button class="icon-btn" data-act="up" ${idx === 0 ? 'disabled' : ''}>↑</button>
          <button class="icon-btn" data-act="down" ${idx === eps.length - 1 ? 'disabled' : ''}>↓</button>
          <button class="btn btn-tonal btn-sm" data-act="play">▶</button>
          <button class="icon-btn" data-act="remove">✕</button>
        </div>
      </div>
    `;
    card.querySelector('[data-act="play"]').onclick = () => playEpisode(ep);
    card.querySelector('[data-act="up"]').onclick = () => moveQueue(idx, idx - 1);
    card.querySelector('[data-act="down"]').onclick = () => moveQueue(idx, idx + 1);
    card.querySelector('[data-act="remove"]').onclick = async () => {
      const next = state.queue.items.filter((_, i) => i !== idx);
      await saveQueue(next);
      await loadAllData();
    };
    listEl.appendChild(card);
  });
}

function renderPodcasts() {
  const container = $('view-container');
  if (!state.podcasts.length) {
    container.innerHTML = `
      <div class="empty-state">
        <h3>${esc(t('libraryEmpty'))}</h3>
        <button id="btn-empty-add" class="btn btn-primary">${esc(t('addPodcast'))}</button>
      </div>`;
    $('btn-empty-add').onclick = openAddPodcastModal;
    return;
  }

  const grid = document.createElement('div');
  grid.className = 'podcasts-grid';
  state.podcasts.forEach((p) => {
    const card = document.createElement('div');
    card.className = 'podcast-card';
    card.innerHTML = `
      <div class="podcast-art-wrap">
        <img src="${esc(safeArtUrl(p.artworkUrl))}" alt="${esc(p.title)}" loading="lazy" />
        ${p.unplayedCount > 0 ? `<span class="podcast-badge">${p.unplayedCount > 99 ? '99+' : p.unplayedCount}</span>` : ''}
      </div>
      <div class="podcast-title">${esc(p.title)}</div>
      <div class="podcast-author">${esc(p.author)}</div>
    `;
    card.onclick = () => {
      state.detailFeedUrl = p.feedUrl;
      state.detailFilter = 'all';
      render();
    };
    grid.appendChild(card);
  });
  container.innerHTML = '';
  container.appendChild(grid);
}

async function renderPodcastDetail(pod) {
  const container = $('view-container');
  container.innerHTML = `<p class="muted">Loading…</p>`;
  const episodes = await api(`/api/v1/episodes?feedUrl=${encodeURIComponent(state.detailFeedUrl)}`);
  const unplayed = episodes.filter((e) => !e.isCompleted && !e.isArchived);
  const shown = state.detailFilter === 'unplayed' ? unplayed : episodes;

  container.innerHTML = `
    <div class="detail-hero">
      <img src="${esc(safeArtUrl(pod?.artworkUrl))}" alt="" />
      <div class="detail-hero-text">
        <h2>${esc(pod?.title || '')}</h2>
        <div class="muted">${esc(pod?.author || '')}</div>
        <p class="muted" style="font-size:0.9rem;margin-top:8px;">${esc(stripHtml(pod?.description || '').slice(0, 260))}</p>
      </div>
    </div>
    <div class="detail-actions">
      <button id="btn-det-mark-all" class="btn btn-tonal btn-sm">${esc(t('markAllPlayed'))}</button>
      <button id="btn-det-unsub" class="btn btn-danger btn-sm">${esc(t('unsubscribe'))}</button>
    </div>
    <div class="segmented">
      <button class="seg-btn ${state.detailFilter === 'all' ? 'active' : ''}" id="f-all">${esc(t('all'))} (${episodes.length})</button>
      <button class="seg-btn ${state.detailFilter === 'unplayed' ? 'active' : ''}" id="f-unp">${esc(t('unplayed'))} (${unplayed.length})</button>
    </div>
    <div id="detail-ep-list" class="episode-list"></div>
  `;

  $('f-all').onclick = () => { state.detailFilter = 'all'; renderPodcastDetail(pod); };
  $('f-unp').onclick = () => { state.detailFilter = 'unplayed'; renderPodcastDetail(pod); };
  $('btn-det-mark-all').onclick = async () => {
    await api('/api/v1/episodes/mark-all-played', {
      method: 'POST',
      body: JSON.stringify({ feedUrl: state.detailFeedUrl }),
    });
    showToast(t('markedPlayed'));
    await loadAllData();
  };
  $('btn-det-unsub').onclick = async () => {
    await api(`/api/v1/podcasts?feedUrl=${encodeURIComponent(state.detailFeedUrl)}`, { method: 'DELETE' });
    state.detailFeedUrl = null;
    await loadAllData();
  };

  const listEl = $('detail-ep-list');
  shown.forEach((ep) => listEl.appendChild(createEpisodeCard(ep, { showPodcastTitle: false, showOlderAction: true })));
}

/* Playback & State Sync */
function playEpisode(ep) {
  const same = state.currentEpisode && state.currentEpisode.feedUrl === ep.feedUrl && state.currentEpisode.guid === ep.guid;
  if (same) {
    if (audio.paused) audio.play(); else audio.pause();
    return;
  }
  state.currentEpisode = ep;
  state.lastSyncedPosSec = -1;
  $('player-bar').classList.remove('hidden');
  $('player-art').src = safeArtUrl(ep.artworkUrl);
  $('player-title').textContent = ep.title;
  $('player-show').textContent = ep.podcastTitle || '';

  const streamUrl = `/api/v1/stream?feedUrl=${encodeURIComponent(ep.feedUrl)}&guid=${encodeURIComponent(ep.guid)}`;
  audio.src = streamUrl;
  audio.playbackRate = state.speed;
  const startSec = ep.isCompleted ? 0 : Math.floor((ep.playbackPositionMs || 0) / 1000);
  audio.addEventListener('loadedmetadata', () => {
    if (startSec > 0 && startSec < audio.duration - 10) {
      audio.currentTime = startSec;
    }
    audio.playbackRate = state.speed;
    audio.play().catch(() => {});
  }, { once: true });
  audio.load();
  render();
}

async function saveEpisodeState(ep, overrides = {}) {
  const now = Date.now();
  const payload = {
    feedUrl: ep.feedUrl,
    guid: ep.guid,
    playbackPositionMs: overrides.playbackPositionMs ?? ep.playbackPositionMs ?? 0,
    isCompleted: overrides.isCompleted ?? ep.isCompleted ?? false,
    isArchived: overrides.isArchived ?? ep.isArchived ?? false,
    lastPlayedAt: overrides.lastPlayedAt ?? now,
    updatedAt: now,
  };
  await api('/api/v1/episodes/state', { method: 'PATCH', body: JSON.stringify(payload) });
}

async function syncCurrentPlayback(force = false, completed = false) {
  const ep = state.currentEpisode;
  if (!ep) return;
  const posSec = Math.floor(audio.currentTime || 0);
  if (!force && Math.abs(posSec - state.lastSyncedPosSec) < 10) return;
  state.lastSyncedPosSec = posSec;
  ep.playbackPositionMs = completed ? 0 : posSec * 1000;
  ep.isCompleted = completed;
  try {
    await saveEpisodeState(ep, {
      playbackPositionMs: ep.playbackPositionMs,
      isCompleted: completed,
    });
  } catch (_) {}
}

async function toggleCompleted(ep) {
  await saveEpisodeState(ep, { isCompleted: !ep.isCompleted, playbackPositionMs: 0 });
  await loadAllData();
}

async function saveQueue(items) {
  await api('/api/v1/queue', {
    method: 'PUT',
    body: JSON.stringify({ items, updatedAt: Date.now() }),
  });
}

async function addToQueueFront(ep) {
  const filtered = (state.queue.items || []).filter((i) => !(i.feedUrl === ep.feedUrl && i.guid === ep.guid));
  await saveQueue([{ feedUrl: ep.feedUrl, guid: ep.guid }, ...filtered]);
  showToast(t('addedToQueue'));
  await loadAllData();
}

async function moveQueue(from, to) {
  const items = [...state.queue.items];
  const [moved] = items.splice(from, 1);
  items.splice(to, 0, moved);
  await saveQueue(items);
  await loadAllData();
}

/* Modals */
function openModal(title, renderFn) {
  $('modal-title').textContent = title;
  const body = $('modal-body');
  body.innerHTML = '';
  renderFn(body);
  $('modal-backdrop').classList.remove('hidden');
}

function closeModal() {
  $('modal-backdrop').classList.add('hidden');
}

function openAddPodcastModal() {
  openModal(t('addPodcast'), (body) => {
    body.innerHTML = `
      <input id="search-input" class="input-text" placeholder="${esc(t('searchPlaceholder'))}" />
      <div id="search-results" class="episode-list"></div>
    `;
    const input = $('search-input');
    const resultsEl = $('search-results');
    let timer;

    input.oninput = () => {
      clearTimeout(timer);
      const q = input.value.trim();
      if (!q) { resultsEl.innerHTML = ''; return; }
      if (/^https?:\/\//i.test(q)) {
        resultsEl.innerHTML = `
          <div class="episode-card">
            <div class="episode-row">
              <div class="ep-info"><div class="ep-title">${esc(q)}</div></div>
              <button id="btn-sub-direct" class="btn btn-primary btn-sm">${esc(t('subscribe'))}</button>
            </div>
          </div>`;
        $('btn-sub-direct').onclick = async () => {
          await api('/api/v1/podcasts', { method: 'POST', body: JSON.stringify({ feedUrl: q }) });
          closeModal();
          await loadAllData();
        };
        return;
      }
      timer = setTimeout(async () => {
        resultsEl.innerHTML = `<p class="muted">…</p>`;
        const items = await api(`/api/v1/search?q=${encodeURIComponent(q)}`);
        const subSet = new Set(state.podcasts.map((p) => p.feedUrl));
        resultsEl.innerHTML = '';
        items.forEach((item) => {
          const isSub = subSet.has(item.feedUrl);
          const row = document.createElement('div');
          row.className = 'episode-card';
          row.innerHTML = `
            <div class="episode-row">
              <img class="ep-art" src="${esc(safeArtUrl(item.artworkUrl))}" alt="" />
              <div class="ep-info">
                <div class="ep-title">${esc(item.title)}</div>
                <div class="ep-meta">${esc(item.author)}</div>
              </div>
              <button class="btn ${isSub ? 'btn-ghost' : 'btn-tonal'} btn-sm" ${isSub ? 'disabled' : ''}>
                ${esc(isSub ? t('subscribed') : t('subscribe'))}
              </button>
            </div>`;
          row.style.cursor = 'pointer';
          row.onclick = (ev) => {
            if (ev.target.closest('button')) return;
            openPodcastPreviewModal(item, isSub);
          };
          row.querySelector('button').onclick = async () => {
            await api('/api/v1/podcasts', { method: 'POST', body: JSON.stringify({ feedUrl: item.feedUrl }) });
            closeModal();
            await loadAllData();
          };
          resultsEl.appendChild(row);
        });
      }, 350);
    };
    setTimeout(() => input.focus(), 50);
  });
}

async function openPodcastPreviewModal(item, isSub) {
  openModal(item.title, async (body) => {
    body.innerHTML = `<p class="muted">Loading…</p>`;
    try {
      const preview = await api(`/api/v1/podcasts/preview?feedUrl=${encodeURIComponent(item.feedUrl)}`);
      const eps = (preview.episodes || []).slice(0, 15);
      body.innerHTML = `
        <div class="detail-hero" style="margin-bottom:12px">
          <img src="${esc(safeArtUrl(preview.artworkUrl || item.artworkUrl))}" alt="" style="width:80px;height:80px;border-radius:16px;object-fit:cover" />
          <div class="detail-hero-text">
            <h3 style="margin:0 0 4px">${esc(preview.title || item.title)}</h3>
            <div class="muted">${esc(preview.author || item.author)}</div>
            <div style="margin-top:10px">
              <button id="btn-prev-sub" class="btn ${isSub ? 'btn-ghost' : 'btn-primary'} btn-sm" ${isSub ? 'disabled' : ''}>
                ${esc(isSub ? t('subscribed') : t('subscribe'))}
              </button>
            </div>
          </div>
        </div>
        ${preview.description ? `<p class="muted" style="font-size:0.9rem;margin-bottom:14px">${esc(stripHtml(preview.description).slice(0, 360))}</p>` : ''}
        <div class="episode-list">
          ${eps.map((e) => `
            <div class="episode-card">
              <div class="ep-title">${esc(e.title)}</div>
              <div class="ep-meta">${[fmtDate(e.publishedAt), fmtDuration(e.durationMs)].filter(Boolean).join(' · ')}</div>
            </div>`).join('')}
        </div>
      `;
      if (!isSub) {
        $('btn-prev-sub').onclick = async () => {
          await api('/api/v1/podcasts', { method: 'POST', body: JSON.stringify({ feedUrl: preview.feedUrl || item.feedUrl }) });
          closeModal();
          await loadAllData();
        };
      }
    } catch (err) {
      body.innerHTML = `<p class="error-text">${esc(err.message)}</p>`;
    }
  });
}

function openSettingsModal() {
  openModal(t('settings'), (body) => {
    body.innerHTML = `
      <div>
        <div class="ep-meta" style="margin-bottom:6px">${esc(t('language'))}</div>
        <div class="segmented" style="margin-bottom:8px">
          <button class="seg-btn ${state.lang === 'en' ? 'active' : ''}" data-lang="en">English</button>
          <button class="seg-btn ${state.lang === 'sv' ? 'active' : ''}" data-lang="sv">Svenska</button>
        </div>
      </div>
      <div>
        <div class="ep-meta" style="margin-bottom:6px">${esc(t('theme'))}</div>
        <div class="segmented" style="margin-bottom:8px">
          <button class="seg-btn ${state.theme === 'system' ? 'active' : ''}" data-th="system">${esc(t('system'))}</button>
          <button class="seg-btn ${state.theme === 'light' ? 'active' : ''}" data-th="light">${esc(t('light'))}</button>
          <button class="seg-btn ${state.theme === 'dark' ? 'active' : ''}" data-th="dark">${esc(t('dark'))}</button>
        </div>
      </div>
      <div>
        <div class="ep-meta" style="margin-bottom:8px">${esc(t('accent'))}</div>
        <div class="swatches">
          <button class="swatch ${state.accent === 'ocean' ? 'active' : ''}" data-ac="ocean" style="background:#006494"></button>
          <button class="swatch ${state.accent === 'forest' ? 'active' : ''}" data-ac="forest" style="background:#2d6a4f"></button>
          <button class="swatch ${state.accent === 'terracotta' ? 'active' : ''}" data-ac="terracotta" style="background:#b5543a"></button>
          <button class="swatch ${state.accent === 'violet' ? 'active' : ''}" data-ac="violet" style="background:#6b4eff"></button>
          <button class="swatch ${state.accent === 'mono' ? 'active' : ''}" data-ac="mono" style="background:#4a4a4a"></button>
        </div>
      </div>
      <div>
        <div class="ep-meta" style="margin-bottom:6px">${esc(t('opmlBackup'))}</div>
        <div style="display:flex;gap:10px;flex-wrap:wrap;">
          <label class="btn btn-tonal btn-sm">${esc(t('importOpml'))}<input id="opml-file" type="file" accept=".opml,.xml" hidden /></label>
          <a href="/api/v1/opml/export" class="btn btn-ghost btn-sm" style="text-decoration:none">${esc(t('exportOpml'))}</a>
          <button id="btn-mark-all-global" class="btn btn-ghost btn-sm">${esc(t('markAllGlobal'))}</button>
        </div>
      </div>
      <div>
        <div class="ep-meta" style="margin-bottom:6px">${esc(t('serverUrlLabel'))}</div>
        <input class="input-text" readonly value="${esc(window.location.origin)}" onclick="this.select()" />
      </div>
      <button id="btn-logout" class="btn btn-danger">${esc(t('signOut'))}</button>
    `;

    body.querySelectorAll('[data-lang]').forEach((b) => {
      b.onclick = () => {
        state.lang = b.dataset.lang;
        localStorage.setItem('podde_lang', state.lang);
        openSettingsModal();
        render();
      };
    });
    body.querySelectorAll('[data-th]').forEach((b) => {
      b.onclick = () => {
        state.theme = b.dataset.th;
        localStorage.setItem('podde_theme', state.theme);
        openSettingsModal();
        applyAppearance();
      };
    });
    body.querySelectorAll('[data-ac]').forEach((b) => {
      b.onclick = () => {
        state.accent = b.dataset.ac;
        localStorage.setItem('podde_accent', state.accent);
        openSettingsModal();
        applyAppearance();
      };
    });
    $('opml-file').onchange = async (e) => {
      const file = e.target.files?.[0];
      if (!file) return;
      const xml = await file.text();
      await fetch('/api/v1/opml/import', { method: 'POST', credentials: 'same-origin', body: xml });
      closeModal();
      await loadAllData();
      showToast(t('refreshed'));
    };
    $('btn-mark-all-global').onclick = async () => {
      await api('/api/v1/episodes/mark-all-played', { method: 'POST', body: '{}' });
      showToast(t('markedPlayed'));
      await loadAllData();
    };
    $('btn-logout').onclick = async () => {
      await api('/api/v1/auth/logout', { method: 'POST' });
      closeModal();
      showLogin();
    };
  });
}

function openNotesModal() {
  const ep = state.currentEpisode;
  if (!ep) return;
  openModal(ep.title, (body) => {
    const plain = stripHtml(ep.descriptionHtml || '');
    if (!plain) {
      body.innerHTML = `<p class="muted">${esc(t('noNotes'))}</p>`;
      return;
    }
    const div = document.createElement('div');
    div.className = 'notes-content';
    // Turn HH:MM:SS or MM:SS timestamps into clickable seek pills
    div.innerHTML = esc(plain).replace(/\b(\d{1,2}):(\d{2})(?::(\d{2}))?\b/g, (m, a, b, c) => {
      const sec = c ? (+a * 3600 + +b * 60 + +c) : (+a * 60 + +b);
      return `<button class="ts-link" data-sec="${sec}">${m}</button>`;
    });
    div.querySelectorAll('.ts-link').forEach((btn) => {
      btn.onclick = () => {
        audio.currentTime = Number(btn.dataset.sec);
        closeModal();
      };
    });
    body.appendChild(div);
  });
}

/* Wire Global Events */
$('login-form').onsubmit = async (e) => {
  e.preventDefault();
  $('login-error').classList.add('hidden');
  try {
    await api('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify({ apiKey: $('login-key').value }),
    });
    $('login-key').value = '';
    showApp();
    await loadAllData();
  } catch (_) {
    $('login-error').textContent = t('invalidKey');
    $('login-error').classList.remove('hidden');
  }
};

document.querySelectorAll('.nav-item, .mobile-nav-item').forEach((btn) => {
  btn.onclick = () => setTab(btn.dataset.tab);
});

$('btn-back').onclick = () => { state.detailFeedUrl = null; render(); };
$('btn-add-podcast').onclick = openAddPodcastModal;
$('btn-mobile-add').onclick = openAddPodcastModal;
$('btn-open-settings').onclick = openSettingsModal;
$('btn-mobile-settings').onclick = openSettingsModal;
$('modal-close').onclick = closeModal;
$('modal-backdrop').onclick = (e) => { if (e.target === $('modal-backdrop')) closeModal(); };
$('btn-refresh').onclick = async () => {
  await api('/api/v1/podcasts/refresh', { method: 'POST' });
  showToast(t('refreshed'));
  await loadAllData();
};

$('btn-play-pause').onclick = () => { if (audio.paused) audio.play(); else audio.pause(); };
$('btn-skip-back').onclick = () => { audio.currentTime = Math.max(0, audio.currentTime - 15); };
$('btn-skip-fwd').onclick = () => { audio.currentTime = Math.min(audio.duration || 0, audio.currentTime + 30); };
$('btn-speed').onclick = () => {
  const idx = (SPEEDS.indexOf(state.speed) + 1) % SPEEDS.length;
  state.speed = SPEEDS[idx];
  localStorage.setItem('podde_speed', String(state.speed));
  audio.playbackRate = state.speed;
  $('btn-speed').textContent = `${state.speed}x`;
};
$('btn-notes').onclick = openNotesModal;
$('player-seek').oninput = () => {
  if (audio.duration) {
    audio.currentTime = (Number($('player-seek').value) / 1000) * audio.duration;
  }
};

audio.onplay = () => { $('btn-play-pause').textContent = '⏸'; render(); };
audio.onpause = () => { $('btn-play-pause').textContent = '▶'; syncCurrentPlayback(true); render(); };
audio.onended = async () => {
  const finished = state.currentEpisode;
  await syncCurrentPlayback(true, true);
  // Remove finished episode from queue if present, then auto-play next queued item
  const remainingItems = (state.queue.items || []).filter(
    (i) => !(finished && i.feedUrl === finished.feedUrl && i.guid === finished.guid)
  );
  if (remainingItems.length !== (state.queue.items || []).length) {
    await saveQueue(remainingItems);
  }
  await loadAllData();
  if (state.queue.episodes && state.queue.episodes.length > 0) {
    playEpisode(state.queue.episodes[0]);
  }
};
window.addEventListener('pagehide', () => { syncCurrentPlayback(true); });
audio.ontimeupdate = () => {
  const dur = audio.duration || 0;
  const cur = audio.currentTime || 0;
  $('player-time').textContent = fmtTimestamp(cur);
  $('player-remaining').textContent = dur > 0 ? `-${fmtTimestamp(Math.max(0, dur - cur))}` : '-0:00';
  if (dur > 0) $('player-seek').value = String(Math.round((cur / dur) * 1000));
  syncCurrentPlayback(false);
};

async function init() {
  applyAppearance();
  $('btn-speed').textContent = `${state.speed}x`;
  try {
    const me = await fetch('/api/v1/auth/me', { credentials: 'same-origin' }).then((r) => r.json());
    if (me.authenticated) {
      showApp();
      await loadAllData();
    } else {
      showLogin();
    }
  } catch (_) {
    showLogin();
  }
}

init();
