(() => {
  const $ = selector => document.querySelector(selector);
  const audio = $("#audio");
  const trackList = $("#tracks");
  const selectedList = $("#selected");
  const tabs = $("#playlist-tabs");
  const titleInput = $("#playlist-title");
  const idInput = $("#playlist-id");
  const descriptionInput = $("#playlist-description");
  const platformNames = {
    snes: "SNES", nes: "NES", gba: "Game Boy Advance", gen: "Mega Drive", psx: "PlayStation",
    n64: "Nintendo 64", "32x": "Sega 32X", "3do": "3DO", "3ds": "Nintendo 3DS", amiga: "Amiga",
    c64: "Commodore 64", dc: "Sega Dreamcast", ds: "Nintendo DS", fds: "Famicom Disk System",
    gb: "Game Boy", gbc: "Game Boy Color", gc: "GameCube", gg: "Sega Game Gear", mame: "Arcade",
    movie: "Movie", ng: "Neo Geo", ngcd: "Neo Geo CD", pc: "Windows", pcfx: "PC-FX",
    ps2: "PlayStation 2", ps3: "PlayStation 3", ps4: "PlayStation 4", psp: "PSP",
    psvita: "PlayStation Vita", scd: "Sega CD", sms: "Sega Master System", ss: "Sega Saturn",
    steam: "Steam", switch: "Nintendo Switch", tg: "TurboGrafx-16", tgcd: "TurboGrafx-CD",
    wii: "Wii", wiiu: "Wii U", x360: "Xbox 360", xb: "Xbox", xb1: "Xbox One", xs: "Xbox Series X|S",
  };
  const platformName = key => platformNames[key] || key || "";
  const state = {
    catalog: { tracks: 0, games: 0, platforms: 0 },
    platforms: [],
    tracks: [],
    total: 0,
    offset: 0,
    games: [],
    gameTotal: 0,
    gameOffset: 0,
    currentGame: null,
    query: "",
    platform: "",
    sort: "alpha",
    searchSeq: 0,
    loading: false,
    collection: { version: 1, playlists: [] },
    currentIndex: -1,
    draft: { id: "", title: "", description: "", tracks: [] },
    playingId: "",
    gamesScroll: 0,
    gameQuery: "",
    lastGame: "",
  };

  const api = async (url, options = {}) => {
    const response = await fetch(url, options);
    let data = {};
    try { data = await response.json(); } catch (_) {}
    if (!response.ok) throw new Error(data.error || `HTTP ${response.status}`);
    return data;
  };
  const post = (url, body) => api(url, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  const escape = value => String(value ?? "");
  const duration = seconds => {
    const total = Math.max(0, Number(seconds) || 0);
    return Math.floor(total / 60) + ":" + String(total % 60).padStart(2, "0");
  };
  const slug = value => {
    let text = String(value || "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "");
    while (text.includes("--")) text = text.replace("--", "-");
    return text;
  };
  let toastTimer;
  const toast = (message, error = false) => {
    const box = $("#toast");
    box.textContent = message;
    box.classList.toggle("error", error);
    box.classList.remove("hidden");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => box.classList.add("hidden"), 2600);
  };

  function element(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined) node.textContent = text;
    return node;
  }

  function trackRow(track, selected = false) {
    const row = element("div", "track-row" + (selected ? " selected-row" : "") + (track.id === state.playingId ? " current" : ""));
    row.dataset.trackId = track.id;
    const play = element("button", "play", track.id === state.playingId && !audio.paused ? "⏸" : "▶");
    play.type = "button";
    play.title = "Слушать";
    play.addEventListener("click", () => togglePlay(track));
    const copy = element("div", "track-copy");
    copy.append(element("strong", "", track.title || "Без названия"));
    const details = [track.game, platformName(track.platform)];
    if (track.rating !== "" && track.rating !== null && track.rating !== undefined && Number(track.rating) > 0) {
      details.push(`★ ${Number(track.rating).toFixed(1)}`);
    }
    copy.append(element("span", "", details.filter(Boolean).join(" · ")));
    const time = element("span", "track-time", duration(track.seconds));
    row.append(play, copy, time);
    if (selected) {
      const actions = element("div", "track-actions");
      const index = state.draft.tracks.findIndex(item => item.id === track.id);
      const up = element("button", "", "↑");
      up.type = "button"; up.title = "Выше"; up.disabled = index <= 0;
      up.addEventListener("click", () => moveTrack(index, -1));
      const down = element("button", "", "↓");
      down.type = "button"; down.title = "Ниже"; down.disabled = index < 0 || index >= state.draft.tracks.length - 1;
      down.addEventListener("click", () => moveTrack(index, 1));
      const remove = element("button", "remove", "×");
      remove.type = "button"; remove.title = "Убрать";
      remove.addEventListener("click", () => removeTrack(track.id));
      actions.append(up, down, remove);
      row.append(actions);
    } else {
      const add = element("button", "add" + (state.draft.tracks.some(item => item.id === track.id) ? " selected" : ""),
        state.draft.tracks.some(item => item.id === track.id) ? "✓" : "+");
      add.type = "button";
      add.dataset.addId = track.id;
      add.title = "Добавить в подборку";
      add.addEventListener("click", () => addTrack(track));
      row.append(add);
    }
    return row;
  }

  function gameRow(game) {
    const row = element("div", "game-row");
    if (state.lastGame === game.platform + "|" + game.game) row.classList.add("recent");
    row.tabIndex = 0;
    const copy = element("div", "game-copy");
    copy.append(element("strong", "", game.game || "Без названия"));
    copy.append(element("span", "", `${platformName(game.platform)} · ${game.tracks} треков`));
    row.append(copy, element("span", "game-arrow", "›"));
    const open = () => openGame(game);
    row.addEventListener("click", open);
    row.addEventListener("keydown", event => {
      if (event.key === "Enter" || event.key === " ") { event.preventDefault(); open(); }
    });
    return row;
  }

  function renderGames() {
    const top = trackList.scrollTop;
    trackList.replaceChildren();
    $("#catalog-heading").textContent = "Игры";
    $("#catalog-back").classList.add("hidden");
    $("#catalog-count").textContent = state.gameTotal ? `${state.gameTotal} игр` : "";
    $("#query").placeholder = "Поиск игры";
    $("#platform").classList.remove("hidden");
    $("#sort").classList.add("hidden");
    if (!state.games.length) {
      const empty = element("div", "empty");
      empty.append(element("div", "", state.loading ? "Загрузка…" : "Игры не найдены"));
      if (!state.loading && state.platform && !platformTrackCount(state.platform)) {
        empty.lastChild.textContent = `Для платформы ${platformName(state.platform)} в каталоге пока нет треков.`;
        empty.append(element("div", "muted", "Можно загрузить список треков прямо с Vizzed."));
        const fetch = element("button", "secondary", "Загрузить с Vizzed");
        fetch.type = "button";
        fetch.addEventListener("click", () => fetchPlatform(state.platform, fetch));
        empty.append(fetch);
      }
      trackList.append(empty);
      trackList.scrollTop = top;
      return;
    }
    for (const game of state.games) trackList.append(gameRow(game));
    trackList.scrollTop = top;
  }

  function renderTracks() {
    const top = trackList.scrollTop;
    trackList.replaceChildren();
    $("#catalog-heading").textContent = state.currentGame ? state.currentGame.game : "Треки";
    $("#catalog-back").classList.toggle("hidden", !state.currentGame);
    $("#catalog-count").textContent = state.total ? `${state.total} треков` : "";
    $("#query").placeholder = state.currentGame ? "Поиск трека в игре" : "Поиск трека";
    $("#platform").classList.toggle("hidden", Boolean(state.currentGame));
    $("#sort").classList.toggle("hidden", !state.currentGame);
    $("#sort").value = state.sort;
    if (!state.tracks.length) {
      trackList.append(element("div", "empty", state.loading ? "Загрузка…" : "Ничего не найдено"));
      trackList.scrollTop = top;
      return;
    }
    for (const track of state.tracks) trackList.append(trackRow(track));
    trackList.scrollTop = top;
  }

  function openGame(game) {
    state.gamesScroll = trackList.scrollTop;
    state.gameQuery = state.query;
    state.lastGame = game.platform + "|" + game.game;
    state.currentGame = game;
    state.query = "";
    $("#query").value = "";
    loadTracks(true);
  }

  function closeGame() {
    state.currentGame = null;
    state.query = state.gameQuery || "";
    $("#query").value = state.query;
    renderGames();
    trackList.scrollTop = state.gamesScroll || 0;
  }

  function platformTrackCount(id) {
    const item = state.platforms.find(platform => platform.id === id);
    return item ? item.tracks : 0;
  }

  async function fetchPlatform(platform, button) {
    if (!platform) return;
    if (!window.confirm(`Загрузить каталог «${platformName(platform)}» с Vizzed? Это может занять несколько минут.`)) return;
    const label = button.textContent;
    button.disabled = true;
    button.textContent = "Загрузка…";
    try {
      const data = await post("/api/platform/fetch", { platform });
      toast(`Загружено ${data.tracks} треков: ${platformName(platform)}`);
      await loadState();
      await loadGames(true);
    } catch (error) {
      toast(error.message, true);
      button.disabled = false;
      button.textContent = label;
    }
  }

  function hasMore() {
    return state.currentGame ? state.offset < state.total : state.gameOffset < state.gameTotal;
  }

  function loadMore() {
    if (state.loading || !hasMore()) return;
    if (state.currentGame) loadTracks(false);
    else loadGames(false);
  }

  function renderSelected() {
    selectedList.replaceChildren();
    $("#selected-count").textContent = state.draft.tracks.length ? `${state.draft.tracks.length} шт.` : "";
    $("#shuffle").disabled = state.draft.tracks.length < 2;
    $("#clear").disabled = !state.draft.tracks.length;
    if (!state.draft.tracks.length) {
      selectedList.append(element("div", "empty", "Добавьте треки из каталога"));
      return;
    }
    for (const track of state.draft.tracks) selectedList.append(trackRow(track, true));
  }

  function updateAddButtons() {
    const ids = new Set(state.draft.tracks.map(track => track.id));
    document.querySelectorAll("[data-add-id]").forEach(button => {
      const on = ids.has(button.dataset.addId);
      button.textContent = on ? "✓" : "+";
      button.classList.toggle("selected", on);
    });
  }

  function addTrack(track) {
    if (!state.draft.tracks.some(item => item.id === track.id)) {
      state.draft.tracks.push(track);
      renderSelected();
      updateAddButtons();
    }
  }

  function removeTrack(id) {
    state.draft.tracks = state.draft.tracks.filter(track => track.id !== id);
    renderSelected();
    updateAddButtons();
  }

  function moveTrack(index, offset) {
    const target = index + offset;
    if (index < 0 || target < 0 || target >= state.draft.tracks.length) return;
    const tracks = state.draft.tracks;
    [tracks[index], tracks[target]] = [tracks[target], tracks[index]];
    renderSelected();
  }

  function shuffleDraft() {
    const tracks = state.draft.tracks;
    for (let i = tracks.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [tracks[i], tracks[j]] = [tracks[j], tracks[i]];
    }
    renderSelected();
    toast("Треки перемешаны");
  }

  function syncPlaying() {
    document.querySelectorAll(".track-row").forEach(row => {
      const on = row.dataset.trackId === state.playingId;
      row.classList.toggle("current", on);
      const play = row.querySelector(".play");
      if (play) play.textContent = on && !audio.paused && !audio.ended ? "⏸" : "▶";
    });
  }

  function togglePlay(track) {
    if (state.playingId === track.id && !audio.ended) {
      if (audio.paused) audio.play().catch(() => {});
      else audio.pause();
      return;
    }
    state.playingId = track.id;
    $("#now").textContent = `${track.title} — ${track.game} · ${platformName(track.platform)}`;
    audio.src = `/media?id=${encodeURIComponent(track.id)}`;
    audio.play().catch(error => toast(`Не удалось включить: ${error.message}`, true));
    syncPlaying();
  }

  ["play", "pause", "ended", "error"].forEach(event => audio.addEventListener(event, () => {
    if (event === "error" && state.playingId) toast("Не удалось воспроизвести трек", true);
    syncPlaying();
  }));

  async function loadState() {
    const data = await api("/api/state");
    state.catalog = data.catalog || state.catalog;
    state.platforms = data.platforms || [];
    $("#stats").textContent = state.catalog.tracks
      ? `Каталог: ${state.catalog.tracks} треков · ${state.catalog.games} игр · ${state.catalog.platforms} платформ · ${state.catalog.builtAt || ""}`
      : "Каталог не собран";
    $("#catalog-count").textContent = state.catalog.tracks ? `${state.catalog.tracks} треков` : "";
    $("#results-path").value = data.results || "";
    $("#cache-mb").value = data.cacheMb || 100;
    const select = $("#platform");
    const previous = state.platform;
    const counts = new Map(state.platforms.map(item => [item.id, item.tracks]));
    const ids = Array.from(new Set([...Object.keys(platformNames), ...counts.keys()]));
    ids.sort((a, b) => platformName(a).localeCompare(platformName(b), "en", { sensitivity: "base" }));
    select.replaceChildren(new Option("Все платформы", ""));
    for (const id of ids) {
      select.append(new Option(`${platformName(id)} · ${counts.get(id) || 0}`, id));
    }
    select.value = previous && ids.includes(previous) ? previous : "";
    state.platform = select.value;
    if (!state.catalog.tracks) $("#settings").classList.remove("hidden");
  }

  async function loadGames(reset = false) {
    if (state.loading && !reset) return;
    if (reset) {
      state.currentGame = null;
      state.games = [];
      state.gameOffset = 0;
      state.gameTotal = 0;
      state.loading = true;
      renderGames();
    }
    const sequence = ++state.searchSeq;
    state.loading = true;
    try {
      const params = new URLSearchParams({
        q: state.query, platform: state.platform, offset: String(state.gameOffset), limit: "100",
      });
      const data = await api("/api/games?" + params);
      if (sequence !== state.searchSeq) return;
      state.gameTotal = data.total || 0;
      state.games = reset ? data.games : state.games.concat(data.games);
      state.gameOffset = state.games.length;
      state.loading = false;
      renderGames();
    } catch (error) {
      if (sequence === state.searchSeq) {
        trackList.replaceChildren(element("div", "empty", error.message));
      }
    } finally {
      if (sequence === state.searchSeq) state.loading = false;
    }
  }

  async function loadTracks(reset = false) {
    if (!state.currentGame) return;
    if (state.loading && !reset) return;
    if (reset) {
      state.tracks = [];
      state.offset = 0;
      state.total = 0;
      state.loading = true;
      renderTracks();
    }
    const sequence = ++state.searchSeq;
    state.loading = true;
    try {
      const params = new URLSearchParams({
        q: state.query,
        platform: state.currentGame.platform,
        game: state.currentGame.game,
        sort: state.sort,
        offset: String(state.offset),
        limit: "100",
      });
      const data = await api("/api/tracks?" + params);
      if (sequence !== state.searchSeq) return;
      if (data.warning) {
        toast(data.warning, true);
        state.sort = "alpha";
        $("#sort").value = "alpha";
      }
      state.total = data.total || 0;
      state.tracks = reset ? data.tracks : state.tracks.concat(data.tracks);
      state.offset = state.tracks.length;
      state.loading = false;
      renderTracks();
    } catch (error) {
      if (sequence === state.searchSeq) {
        trackList.replaceChildren(element("div", "empty", error.message));
      }
    } finally {
      if (sequence === state.searchSeq) state.loading = false;
    }
  }

  function fillDraft(playlist, index) {
    state.currentIndex = index;
    state.draft = {
      id: playlist.id || "",
      title: playlist.title || "",
      description: playlist.description || "",
      tracks: (playlist.tracks || []).slice(),
    };
    titleInput.value = state.draft.title;
    idInput.value = state.draft.id;
    descriptionInput.value = state.draft.description;
    renderTabs();
    renderSelected();
    updateAddButtons();
  }

  function newDraft() {
    fillDraft({ id: "", title: "", description: "", tracks: [] }, -1);
    titleInput.focus();
  }

  function renderTabs() {
    tabs.replaceChildren();
    state.collection.playlists.forEach((playlist, index) => {
      const button = element("button", "tab" + (index === state.currentIndex ? " active" : ""), playlist.title || `Подборка ${index + 1}`);
      button.type = "button";
      button.addEventListener("click", () => fillDraft(playlist, index));
      tabs.append(button);
    });
    if (!state.collection.playlists.length) tabs.append(element("span", "muted", "Сохранённых подборок пока нет"));
  }

  async function loadPlaylists() {
    state.collection = await api("/api/playlists");
    if (!Array.isArray(state.collection.playlists)) state.collection = { version: 1, playlists: [] };
    renderTabs();
    if (state.collection.playlists.length) fillDraft(state.collection.playlists[0], 0);
    else newDraft();
  }

  async function saveDraft() {
    const title = titleInput.value.trim();
    if (!title) { titleInput.focus(); toast("Укажите название подборки", true); return; }
    if (!state.draft.tracks.length) { toast("Добавьте хотя бы один трек", true); return; }
    let id = idInput.value.trim() || slug(title) || `playlist-${state.collection.playlists.length + 1}`;
    const used = new Set(state.collection.playlists
      .filter((_, index) => index !== state.currentIndex).map(playlist => playlist.id));
    while (used.has(id)) id += "-2";
    const playlist = {
      id,
      title,
      description: descriptionInput.value.trim(),
      cover: state.draft.tracks[0]?.artwork || "",
      tracks: state.draft.tracks.slice(),
    };
    if (state.currentIndex >= 0) state.collection.playlists[state.currentIndex] = playlist;
    else {
      state.collection.playlists.push(playlist);
      state.currentIndex = state.collection.playlists.length - 1;
    }
    try {
      state.collection = await post("/api/playlists", state.collection);
      fillDraft(state.collection.playlists[state.currentIndex], state.currentIndex);
      toast("Подборка сохранена");
    } catch (error) {
      toast(error.message, true);
    }
  }

  async function deleteDraft() {
    if (state.currentIndex < 0) { newDraft(); return; }
    state.collection.playlists.splice(state.currentIndex, 1);
    try {
      state.collection = await post("/api/playlists", state.collection);
      if (state.collection.playlists.length) fillDraft(state.collection.playlists[0], 0);
      else newDraft();
      toast("Подборка удалена");
    } catch (error) {
      toast(error.message, true);
    }
  }

  $("#query").addEventListener("input", event => {
    state.query = event.target.value.trim();
    clearTimeout(state.searchTimer);
    state.searchTimer = setTimeout(() => state.currentGame ? loadTracks(true) : loadGames(true), 250);
  });
  $("#platform").addEventListener("change", event => {
    state.platform = event.target.value;
    state.currentGame = null;
    state.query = "";
    $("#query").value = "";
    loadGames(true);
  });
  $("#sort").addEventListener("change", event => {
    state.sort = event.target.value;
    if (state.currentGame) loadTracks(true);
  });
  $("#catalog-back").addEventListener("click", closeGame);
  trackList.addEventListener("scroll", () => {
    if (trackList.scrollTop + trackList.clientHeight >= trackList.scrollHeight - 240) loadMore();
  }, { passive: true });
  $("#shuffle").addEventListener("click", shuffleDraft);
  $("#new-playlist").addEventListener("click", newDraft);
  $("#save-playlist").addEventListener("click", saveDraft);
  $("#delete-playlist").addEventListener("click", deleteDraft);
  $("#clear").addEventListener("click", () => { state.draft.tracks = []; renderSelected(); updateAddButtons(); });
  titleInput.addEventListener("input", () => {
    if (!idInput.value.trim()) idInput.value = slug(titleInput.value);
  });
  $("#settings-toggle").addEventListener("click", () => $("#settings").classList.toggle("hidden"));
  $("#rebuild").addEventListener("click", async () => {
    const button = $("#rebuild");
    const status = $("#settings-status");
    button.disabled = true;
    status.textContent = "Строю каталог…";
    try {
      const data = await post("/api/catalog/rebuild", { results: $("#results-path").value.trim() });
      status.textContent = `Готово: ${data.catalog.tracks} треков, ${data.catalog.games} игр`;
      await loadState();
      state.currentGame = null;
      await loadGames(true);
      toast("Каталог обновлён");
    } catch (error) {
      status.textContent = error.message;
      toast(error.message, true);
    } finally {
      button.disabled = false;
    }
  });
  $("#cache-mb").addEventListener("change", async event => {
    try {
      await post("/api/config", { cache_mb: Number(event.target.value) || 100 });
      toast("Размер кэша сохранён");
    } catch (error) { toast(error.message, true); }
  });
  $("#import-file").addEventListener("change", async event => {
    const file = event.target.files && event.target.files[0];
    if (!file) return;
    try {
      const data = JSON.parse(await file.text());
      if (!data || !Array.isArray(data.playlists)) throw new Error("В файле нет массива playlists");
      state.collection = await post("/api/playlists", data);
      await loadPlaylists();
      toast("Подборки импортированы");
    } catch (error) {
      toast(error.message, true);
    } finally {
      event.target.value = "";
    }
  });

  loadState().then(() => loadGames(true)).catch(error => {
    $("#stats").textContent = error.message;
  });
  loadPlaylists().catch(error => toast(error.message, true));
})();
