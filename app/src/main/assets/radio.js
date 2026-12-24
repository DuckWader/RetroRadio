(() => {
  const root = document.getElementById("retro-radio-preview");
  const newYearSeason = date => {
    const month=date.getMonth()+1, day=date.getDate();
    return (month===12 && day>=10) || (month===1 && day<=15);
  };
  const syncNewYearTheme = () => root.classList.toggle("rr-newyear",newYearSeason(new Date()));
  syncNewYearTheme();
  document.addEventListener("visibilitychange",() => { if (!document.hidden) syncNewYearTheme(); });
  const {image,glyphImages,platformLogos} = RetroAssets;
  const platforms = {
    snes:"SNES", nes:"NES", gba:"Game Boy Advance", gen:"Mega Drive", psx:"PlayStation", n64:"Nintendo 64",
    "32x":"Sega 32X", "3do":"3DO", "3ds":"Nintendo 3DS", amiga:"Amiga", c64:"Commodore 64",
    dc:"Sega Dreamcast", ds:"Nintendo DS", fds:"Famicom Disk System", gb:"Game Boy", gbc:"Game Boy Color",
    gc:"GameCube", gg:"Sega Game Gear", mame:"Arcade", movie:"Movie", ng:"Neo Geo", ngcd:"Neo Geo CD",
    pc:"Windows", pcfx:"PC-FX", ps2:"PlayStation 2", ps3:"PlayStation 3", ps4:"PlayStation 4",
    psp:"PSP", psvita:"PlayStation Vita", scd:"Sega CD", sms:"Sega Master System", ss:"Sega Saturn",
    steam:"Steam", switch:"Nintendo Switch", tg:"TurboGrafx-16", tgcd:"TurboGrafx-CD",
    wii:"Wii", wiiu:"Wii U", x360:"Xbox 360", xb:"Xbox", xb1:"Xbox One", xs:"Xbox Series X|S"
  };
  const beta=window.MegaBeta;
  const platformOrder=new Intl.Collator(undefined,{numeric:true,sensitivity:"base"});
  // The beta index may not cover every platform yet, but the catalogue and the
  // platform picker still offer the complete set. Radio falls back to the live
  // Vizzed catalogue when a chosen platform is missing from the index.
  const platformEntries=Object.entries(platforms)
    .sort((a,b)=>platformOrder.compare(a[1],b[1]));
  const byId = new Map();
  const tabs = [["radio","radio","Радио"],["search","search","Поиск"],["platforms","gamepad","Платформы"],["tops","star","Топы"],["library","library","Медиатека"]];
  const headings = {radio:"RetroRadio",search:"Поиск",platforms:"Платформы",tops:"Топы",library:"Медиатека",settings:"Настройки"};
  const repeatLabels = {off:"Выключен",one:"Трек",all:"Очередь"};
  const effects=RetroVisuals.modes;
  const homeEffects=[{id:"art",name:"Пиксель-арт"},...effects.filter(effect => effect.id!=="none")];
  const sleepOptions=[0,15,30,45,60,90,120];
  const state = {
    page:"radio", from:"radio", browse:"", game:null, chart:"", library:"liked", searchType:"tracks", query:"",
    platforms:new Set(), platformMode:"all", draft:new Set(), showAllPlatforms:false, searchPlatform:"", soundtrack:"", visual:0, home:"top",
    short:true, shortSeconds:20, autoDownload:false, queue:[], upcoming:[], history:[], index:0,
    playing:false, wantsPlay:false, buffering:false, radio:false, station:false, startingStation:false, recommendationQueue:false,
    position:0, duration:0, loadingRadio:false, pendingDownloads:new Set(),
    liked:new Set(), disliked:new Set(), saved:new Set(), repeat:"off", shuffle:false, deadline:0, sleepMinutes:0, sleepResetOnMotion:false,
    gameQueue:false, moreGames:false, loadingGame:"",
    community:[], communityLoaded:false, communityLoading:false, communityError:"", communitySort:"newest",
    mine:[], mineLoaded:false, mineLoading:false, mineError:"", playlist:"", playlistTab:"mine", authorName:"", playlistForm:{}, sheetError:"",
    likedGames:new Map(), dislikedGames:new Map(),
    effect:"bars", covers:true, fullEffect:"", language:RetroI18n.defaultLanguage(), version:"",
    downloadFolder:"Music/RetroRadio", customFolder:false, folderAccess:false, sheet:null,
    indexReady:false, indexDownloading:false, indexProgress:0, indexError:""
  };
  const feed = () => ({rows:[],page:0,pages:1,loading:false,error:"",token:0});
  const topFeeds = new Map();
  const topLifetime=24*60*60*1000;
  let searchFeed = feed();
  const homeFeeds = new Map([["radio",feed()],["games",feed()]]);
  if (beta) state.home="playlists";
  let pendingRadioDownload=false;
  function indexSkipped() {
    try { return localStorage.getItem("radioIndexSkipped")==="1"; }
    catch { return false; }
  }
  const feedSession=Date.now().toString(36);
  let playerReady = false;
  let nextToken = 0;
  let searchTimeout;
  let seeking = false;
  let previousPageKey = "";
  let visualActive = false;
  let effectNotice;
  let fullHudTimer;
  let homeHudTimer;
  let fullHudKey = "";
  let ambienceFill = false;
  const requests = new Map();
  const header = root.querySelector(".rr-header");
  const main = root.querySelector(".rr-main");
  const footer = root.querySelector(".rr-footer");
  const playerPanel = root.querySelector(".rr-player-panel");
  const playerButtonsSize = new ResizeObserver(([entry]) => {
    const buttons=entry.target;
    buttons.parentElement?.style.setProperty("--rr-player-buttons-height",`${buttons.offsetHeight}px`);
  });
  const playerTitleSize = new ResizeObserver(entries => entries.forEach(entry => fitPlayerTitle(entry.target)));
  const fullPanel = root.querySelector(".rr-full-visual");
  const overlay = root.querySelector(".rr-overlay");
  const toast = root.querySelector(".rr-toast");
  const current = () => byId.get(state.queue[state.index]);
  const escape = value => String(value).replace(/[&<>"']/g, char => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"})[char]);
  const time = seconds => Math.floor(seconds / 60) + ":" + String(seconds % 60).padStart(2,"0");
  const trackTime = track => track.seconds ? time(track.seconds) : "—";
  const detailsOf = track => [track.game,platforms[track.platform]].filter(Boolean).join(" · ");
  const playerDetails = track => [track.game,platforms[track.platform],track.artist]
    .filter(part=>part?.trim()).join(" · ");
  const scrollingText = text => `<span class="rr-title-strip"><span>${escape(text)}</span><span aria-hidden="true">${escape(text)}</span></span>`;
  const t = label => RetroI18n.translate(label,state.language);
  const localize = region => RetroI18n.localize(region,state.language);
  const button = (action, label, style="", extra="") => `<button type="button" data-action="${action}" class="${style}" ${extra}>${label}</button>`;
  const pixel = name => `<span aria-hidden="true" class="rr-pixel" data-pixel="${name}" style="--rr-glyph:url('${glyphImages[name]}')"></span>`;
  const withIcon = (name, label) => `<span class="rr-with-icon">${pixel(name)}${label}</span>`;
  const icon = (action, symbol, name, style="", extra="", detail="") => button(action,pixel(symbol)+detail,"rr-icon "+style,`aria-label="${escape(name)}" data-tooltip="${escape(name)}" ${extra}`);
  const chip = (action, label, on, extra="") => button(action,label,"rr-chip",`aria-pressed="${on}" ${extra}`);
  const thumb = (key, css="rr-thumb") => `<img class="${css}" src="${image[key] || image.moon}" alt="">`;
  const artwork = (track, css="rr-thumb") => {
    const fallback=css==="rr-thumb" ? (image[track.platform] || image.moon) : image.moon;
    const local=state.saved.has(track.id);
    const src=local ? "https://offline.retroradio.invalid/artwork/"+track.id : track.artwork || fallback;
    const backup=local && track.artwork ? `data-artwork-remote="${escape(track.artwork)}"` : "";
    const platform=local || track.artwork ? `data-artwork-platform="${escape(track.platform)}"` : "";
    return `<img class="${css}" src="${escape(src)}" alt="" ${css==="rr-thumb" ? 'loading="lazy"' : ""} ${platform} ${backup}>`;
  };
  const platformArt = key => `<img src="${key==="movie" ? "movie-wordmark.png" : platformLogos[key]}" alt="">`;
  const heading = label => `<h2>${escape(label)}</h2>`;
  const formatTimer = () => state.deadline ? t("Осталось "+time(Math.max(0,Math.ceil((state.deadline-Date.now())/1000)))) : t("Выключен");
  const timerMinutes = () => String(Math.max(0,Math.ceil((state.deadline-Date.now())/60000))).padStart(2,"0");
  const empty = message => `<p class="rr-empty">${escape(message)}</p>`;
  const pacman = '<img class="rr-pacman" src="pacman-loader.webp" alt="">';
  const loading = (label,style="") => `<span class="rr-loading ${style}" role="status" aria-label="${escape(label)}">${pacman}</span>`;
  const playIcon = (style="") => icon("toggle-play",state.wantsPlay ? "pause" : "play",state.wantsPlay ? "Пауза" : "Воспроизвести",style);
  function indexStatusText() {
    if (state.indexDownloading) return `Загрузка… ${state.indexProgress}%`;
    return state.indexReady ? "Загружена" : "Не загружена · ~50 МБ";
  }
  function indexProgressBlock() {
    return `<div class="rr-index-progress" role="status" aria-live="polite">
      <div class="rr-index-progress-head"><span>Загрузка базы рекомендаций…</span><span data-index-percent>${state.indexProgress}%</span></div>
      <div class="rr-index-bar" role="progressbar" aria-label="Загрузка базы рекомендаций" aria-valuemin="0" aria-valuemax="100" aria-valuenow="${state.indexProgress}"><span data-index-bar style="width:${state.indexProgress}%"></span></div>
    </div>`;
  }
  function updateIndexDom() {
    root.querySelectorAll("[data-index-bar]").forEach(el => { el.style.width=state.indexProgress+"%"; });
    root.querySelectorAll("[data-index-percent]").forEach(el => { el.textContent=state.indexProgress+"%"; });
    root.querySelectorAll(".rr-index-bar").forEach(el => el.setAttribute("aria-valuenow",String(state.indexProgress)));
    root.querySelectorAll("[data-index-status]").forEach(el => { el.textContent=t(indexStatusText()); });
  }
  function rowFeedback(id) {
    const liked = state.liked.has(id);
    const disliked = state.disliked.has(id);
    return icon(disliked ? "dislike" : "like",disliked ? "heartSlash" : liked ? "heart" : "heartOutline",
      disliked ? "Убрать дизлайк" : liked ? "Убрать лайк" : "Поставить лайк",
      "rr-feedback "+(disliked ? "rr-rejected" : liked ? "rr-on" : ""),`data-id="${id}" aria-pressed="${liked || disliked}"`);
  }
  const isPlayingTrack = track => state.wantsPlay && current()?.id===track.id;
  const trackRow = (track, rank="", actions=true) => `<div class="rr-row ${isPlayingTrack(track) ? "rr-current-row" : ""}" ${isPlayingTrack(track) ? 'aria-current="true"' : ""}>
    ${button("play-track",`<span class="rr-lead">${rank ? `<span class="rr-rank">${rank}</span>` : ""}${artwork(track)}</span>
    <span class="rr-copy" data-original><span>${escape(track.title)}</span><span class="rr-muted">${escape(detailsOf(track))}</span></span><span class="rr-time">${trackTime(track)}</span>`,"rr-track",`data-id="${track.id}" title="${escape(track.title)}"`)}
    ${actions ? `<div class="rr-row-actions">${rowFeedback(track.id)}${icon("track-menu","more","Действия с треком","",`data-id="${track.id}"`)}</div>` : ""}
  </div>`;
  const list = (rows, ranked=false) => rows.length ? `<div class="rr-list">${rows.map((track,index) => trackRow(track,ranked ? index+1 : "")).join("")}</div>` : empty("Треки не найдены");
  const chartTracks = (key=state.chart) => topFeeds.get(key)?.rows || [];
  const radioChart = () => state.chart;
  const minePlaylist = id => state.mine.find(playlist => playlist.id===id) || null;
  const communityPlaylist = id => state.community.find(playlist => playlist.id===id) || null;
  const selectedPlaylist = () => {
    const own = minePlaylist(state.playlist);
    const pub = communityPlaylist(state.playlist);
    if (own) return pub ? {...pub,...own,like_count:Math.max(0,Number(own.like_count) || 0),
      liked:Boolean(own.liked),tracks:own.tracks} : own;
    return pub || null;
  };
  const homeTracks = () => state.home==="top" ? chartTracks(radioChart()) :
    state.home==="playlists" ? (selectedPlaylist()?.tracks || []) :
    homeFeeds.get(state.home)?.rows ?? [...state.liked].map(id => byId.get(id)).filter(Boolean);
  const chartTitle = chart => "Топ треков: "+(platforms[chart] || "все платформы");
  function send(command, payload={}) {
    window.RetroAndroid.send(JSON.stringify({command,...payload}));
  }
  function loadFeed(model, kind, params, page) {
    if (model.loading) return;
    model.loading=true;
    model.error="";
    model.requestPage=page;
    model.token=++nextToken;
    requests.set(model.token,model);
    send(kind,{...params,token:model.token,page});
  }
  function topModel(key) {
    if (topFeeds.has(key)) return topFeeds.get(key);
    const model={...feed(),chart:key,checkedAt:0};
    try {
      const saved=JSON.parse(localStorage.getItem("top:"+key));
      if (saved && Number.isInteger(saved.page) && saved.page>0
          && Number.isInteger(saved.pages) && saved.pages>=saved.page
          && Number.isFinite(saved.checkedAt) && Array.isArray(saved.rows)
          && saved.rows.every(track=>track && /^[0-9]{1,12}$/.test(track.id) && typeof track.title==="string"
            && typeof track.game==="string" && typeof track.platform==="string")) {
        const {rows,page,pages,checkedAt}=saved;
        Object.assign(model,{rows,page,pages,checkedAt});
        addTracks(rows);
      }
    } catch {}
    topFeeds.set(key,model);
    return model;
  }
  function saveTop(model) {
    const {rows,page,pages,checkedAt}=model;
    try { localStorage.setItem("top:"+model.chart,JSON.stringify({rows,page,pages,checkedAt})); }
    catch {}
  }
  function loadTop(key, more=false) {
    const model=topModel(key);
    const age=Date.now()-model.checkedAt;
    if (!more && (model.page ? age>=0 && age<topLifetime : model.error)) return;
    if (more && !model.error && model.page>=model.pages) return;
    const page=more ? (model.error ? model.requestPage : model.page+1) : 1;
    loadFeed(model,"top",{platform:key},page);
  }
  function loadHome(force=false, more=false) {
    if (beta && !beta.complete) return;
    if (state.home==="top") { loadTop(radioChart()); return; }
    if (state.home==="playlists") {
      loadCommunity(force);
      return;
    }
    let model=homeFeeds.get(state.home);
    if (!model || !playerReady) return;
    const kind=state.home==="games" ? "gamePicks" : "random";
    const keys=selectedPlatforms();
    const key=JSON.stringify([keys.slice().sort(),state.short ? state.shortSeconds : 0,
      [...state.disliked].sort(),[...state.dislikedGames.keys()].sort()]);
    if (key!==model.key || (force && !model.loading)) {
      const previous=model;
      requests.delete(previous.token);
      model={...feed(),key};
      homeFeeds.set(state.home,model);
      discardQueueOnly(previous.rows.map(track => track.id));
    }
    if (more) {
      if (model.loading || (!model.error && model.page && model.page>=model.pages)) return;
      const shown=model.rows.slice(-240).map(track=>[track.id,gameKey(track)]);
      loadFeed(model,kind,{platforms:keys,shown},model.page+1);
    } else if (!model.page && !model.error) {
      loadFeed(model,kind,{platforms:keys},1);
    }
  }
  let communityToken=0;
  let communityTimer=0;
  let communityRetries=0;
  let mineToken=0;
  let mineTimer=0;
  let playlistBusy=false;
  const playlistCallbacks=new Map();
  function sendPlaylist(op, payload={}, callback=null) {
    const token=++nextToken;
    if (callback) playlistCallbacks.set(token,callback);
    send("playlists",{op,...payload,token});
    return token;
  }
  function loadCommunity(force=false) {
    if (!playerReady || state.communityLoading) return;
    if (!force && (state.communityLoaded || state.communityError)) return;
    state.communityLoading=true;
    state.communityError="";
    communityToken=++nextToken;
    send("playlists",{op:"community",token:communityToken});
    scheduleCommunityTimeout();
  }
  function scheduleCommunityTimeout() {
    clearTimeout(communityTimer);
    communityTimer=setTimeout(() => {
      if (!state.communityLoading) return;
      state.communityLoading=false;
      if (communityRetries < 1) {
        communityRetries++;
        loadCommunity(true);
        return;
      }
      state.communityLoaded=true;
      state.communityError="network";
      if (state.page==="radio") render();
    }, 10000);
  }
  function loadMine(force=false) {
    if (!playerReady || state.mineLoading) return;
    if (!force && state.mineLoaded) return;
    state.mineLoading=true;
    state.mineError="";
    mineToken=++nextToken;
    send("playlists",{op:"mine",token:mineToken});
    clearTimeout(mineTimer);
    mineTimer=setTimeout(() => {
      if (!state.mineLoading) return;
      state.mineLoading=false;
      state.mineError="server";
      if (state.page==="library" || state.sheet?.kind==="playlist-pick") render();
    }, 8000);
  }
  function loadSearch(more=false) {
    clearTimeout(searchTimeout);
    if (!more) searchFeed=feed();
    const query=state.query.trim();
    if (!query && !state.game) return;
    if (!state.game && state.searchType==="playlists") {
      loadCommunity();
      return;
    }
    loadFeed(searchFeed,"search",{
      query,
      gameId:state.game?.gameId || state.soundtrackId || "",
      game:state.game?.game || state.soundtrack,
      platform:state.game?.platform || state.searchPlatform,
      games:!state.game && !state.soundtrack && state.searchType==="games",
      composer:!state.game && !state.soundtrack && state.searchType==="composer"
    },more ? searchFeed.page+1 : 1);
  }
  function feedStatus(model, kind, key="") {
    if (!model) return "";
    if (model.loading) {
      return kind==="top" && model.page && model.requestPage===1 ? "" : loading("Загрузка…");
    }
    const extra=`data-kind="${kind}" data-platform="${key}"`;
    if (model.error) return empty(model.error)+button("more-feed","Повторить","",extra);
    if (model.page < model.pages && model.page > 0) return button("more-feed","Показать ещё","",extra);
    return "";
  }
  function canvas(effect) {
    const mode=effects.find(item => item.id===effect);
    const style=mode?.bandwidth ? " rr-canvas-spectrum" : mode?.renderer ? " rr-canvas-wave" : "";
    return `<canvas class="rr-canvas${style}" width="${mode?.bandwidth ? 75 : 76}" height="16" aria-hidden="true" data-effect="${effect}"></canvas>`;
  }
  const homeChoices=[["top","Топ треков"],["radio","Случайные треки"],["liked","Любимые треки"],["games","Случайные игры"]];
  if (beta) homeChoices.push(["playlists","Плейлисты сообщества"]);
  const timerChoices=sleepOptions.map(minutes => [String(minutes),minutes ? minutes+" мин" : "Выключен"]);
  const allPlatformChoices=[["","Все платформы"],...platformEntries];
  const chartChoices=[["","Все платформы"],...platformEntries];
  const selectors={
    chart:() => ["Платформа",state.chart,chartChoices],
    searchPlatform:() => ["Платформа",state.searchPlatform,allPlatformChoices],
    sleep:() => ["Таймер сна",String(state.sleepMinutes),timerChoices],
    effect:() => ["Визуализация в плеере",state.effect,effects.map(({id,name})=>[id,name])],
    language:() => ["Язык",state.language,[["ru","Русский"],["en","English"]]],
    home:() => ["Подборка на главной",state.home,homeChoices]
  };
  const selectorAttributes = id => `data-select="${id}" aria-haspopup="dialog" aria-expanded="${state.sheet?.kind==="select" && state.sheet.id===id}"`;
  function selector(id) {
    const [name,value,items]=selectors[id]();
    const entry=items.find(([key])=>key===value) || items[0];
    const label=entry ? entry[1] : value;
    return button("open-select",`<span>${escape(label)}</span><span aria-hidden="true">▾</span>`,"rr-select",`aria-label="${escape(t(name)+" · "+t(label))}" ${selectorAttributes(id)}`);
  }
  function selectorRow(id, details="") {
    return `<div class="rr-control"><span>${escape(selectors[id]()[0])}${details}</span>${selector(id)}</div>`;
  }
  function visualizer() {
    return `<div class="rr-visualizer" aria-label="Визуализация радио">
      <div class="rr-visual-track" data-gesture="visualizer" tabindex="0" aria-label="Выбор визуализации" style="transform:translateX(-${state.visual*100}%)">
        ${homeEffects.map((effect,index) => `<div class="rr-visual-slide" aria-label="${effect.name}" aria-hidden="${index!==state.visual}">${index ? canvas(effect.id) : thumb("radio","rr-hero")}</div>`).join("")}
      </div>
      <div class="rr-visual-hud${homeHudTimer!==undefined ? " is-visible" : ""}">
        <div class="rr-visual-dots" role="group" aria-label="Выбор визуализации">
          ${homeEffects.map(({name},index) => button("visual",'<span aria-hidden="true"></span>',"rr-dot",`data-index="${index}" aria-pressed="${index===state.visual}" aria-label="${name}" data-tooltip="${name}"`)).join("")}
        </div>${icon("full-visual","fullscreen","На весь экран","rr-expand-visual")}
      </div></div>`;
  }
  const gameKey = track => track.platform+"|"+track.game.trim().toLowerCase();
  const groups = rows => [...new Map(rows.filter(track => track?.platform && track.game)
    .map(track => [gameKey(track),track])).values()];
  const gameTracks = () => {
    const key=gameKey(state.game);
    const local=[...state.saved].map(id=>byId.get(id)).filter(track=>track && gameKey(track)===key);
    return [...new Map([...searchFeed.rows,...local].map(track=>[track.id,track])).values()];
  };
  const games = (rows, play=false) => {
    const entries=groups(rows);
    const currentGame=state.wantsPlay && current() ? gameKey(current()) : "";
    return entries.length ? `<div class="rr-list">${entries.map(track => {
      const active=play && gameKey(track)===currentGame;
      const busy=play && gameKey(track)===state.loadingGame;
      return `<div class="rr-row${active ? ' rr-current-row' : ''}" ${active ? 'aria-current="true"' : ''}>
        ${button(play ? "play-home-game" : "open-game",`${busy ? loading("Загрузка…","rr-game-loading") : artwork(track)}<span class="rr-copy" data-original><span>${escape(track.game)}</span><span class="rr-muted">${platforms[track.platform]}</span></span>`,"rr-track",`data-id="${track.id}" ${busy ? 'disabled aria-busy="true"' : ''}`)}
        <div class="rr-row-actions">${gameFeedback(track,true)}</div></div>`;
    }).join("")}</div>` : empty("Игры не найдены");
  };
  function gameFeedback(track, compact=false) {
    const key=gameKey(track);
    const liked=state.likedGames.has(key);
    const disliked=state.dislikedGames.has(key);
    return [[true,liked],[false,disliked]].map(([positive,on]) => {
      const symbol=positive ? (on ? "heart" : "heartOutline") : "heartSlash";
      const title=positive ? (on ? "Убрать лайк игры" : "Поставить лайк игре")
        : (on ? "Убрать дизлайк игры" : "Исключить игру из радио");
      const action=positive ? "like-game" : "dislike-game";
      const css=on ? (positive ? "rr-on" : "rr-rejected") : "";
      const attrs=`data-id="${track.id}" aria-pressed="${on}"`;
      const label=positive ? "Лайк игре" : "Дизлайк игре";
      return compact ? icon(action,symbol,title,css,attrs)
        : button(action,withIcon(symbol,label),css,`${attrs} aria-label="${escape(title)}"`);
    }).join("");
  }
  const playlistErrors = {
    title:"Введите название плейлиста",
    description:"Слишком длинное описание",
    author_name:"Укажите имя автора",
    nickname_taken:"Это имя уже занято другим автором",
    banned:"Устройство заблокировано модератором",
    local_track:"В публичный плейлист можно добавлять только треки Vizzed",
    empty_public:"В публичном плейлисте должен остаться хотя бы один трек",
    tracks:"Не удалось сохранить треки",
    duplicate_track:"Этот трек уже есть в плейлисте",
    limit_tracks:"Слишком много треков в плейлисте",
    limit_device:"Слишком много плейлистов на устройстве",
    limit_total:"Сервер перегружен, попробуйте позже",
    forbidden:"Нет доступа к изменению плейлиста",
    not_found:"Плейлист не найден",
    device_id:"Ошибка устройства",
    network:"Нет соединения с сервером плейлистов",
    server:"Ошибка сервера плейлистов",
    reason:"Слишком длинная причина жалобы",
    too_large:"Плейлист слишком большой",
    json:"Ошибка запроса",
    body:"Ошибка запроса",
    method:"Ошибка запроса",
    liked:"Ошибка избранного",
    cover:"Ошибка обложки",
    id:"Ошибка плейлиста",
    unknown_action:"Не удалось выполнить действие"
  };
  const playlistErrorText = code => playlistErrors[code] || playlistErrors.unknown_action;
  const communitySortChoices=[["newest","Сначала новые"],["oldest","Сначала старые"],["alphabet","По алфавиту"],["likes","По лайкам"]];
  const communitySortLabel = () => (communitySortChoices.find(([key])=>key===state.communitySort) || communitySortChoices[0])[1];
  const playlistCreatedAt = playlist => Number(playlist.created_at || playlist.updated_at || 0);
  function sortedCommunity() {
    const items=[...state.community];
    const newest=(a,b)=>playlistCreatedAt(b)-playlistCreatedAt(a) || String(a.id||"").localeCompare(String(b.id||""));
    const oldest=(a,b)=>playlistCreatedAt(a)-playlistCreatedAt(b) || String(a.id||"").localeCompare(String(b.id||""));
    if (state.communitySort==="oldest") return items.sort(oldest);
    if (state.communitySort==="alphabet") return items.sort((a,b) =>
      String(a.title||"").localeCompare(String(b.title||""),state.language==="ru" ? "ru" : "en",{numeric:true,sensitivity:"base"}) || newest(a,b));
    if (state.communitySort==="likes") return items.sort((a,b) =>
      (Number(b.like_count)||0)-(Number(a.like_count)||0) || newest(a,b));
    return items.sort(newest);
  }
  const isVizzedTrack = track => Boolean(track) && /^[0-9]{1,12}$/.test(track.id) && Boolean(track.audio);
  const playlistTrackCount = playlist => playlist.track_count ?? playlist.tracks?.length ?? 0;
  const playlistLikeCount = playlist => playlist.is_public === false ? 0 : (playlist.like_count || 0);
  const playlistStats = playlist => `Треков: ${playlistTrackCount(playlist)} · Лайков: ${playlistLikeCount(playlist)}`;
  const playlistCover = playlist => {
    const cover=playlist.tracks?.[0];
    return cover ? artwork(cover) : thumb("radio");
  };
  const librarySelectedPlaylist = () => state.playlistTab==="favorites" ? selectedPlaylist() : minePlaylist(state.playlist);
  const currentPlaylist = () => state.page==="library" && state.library==="playlists" && state.playlistTab!=="favorites"
    ? librarySelectedPlaylist() : selectedPlaylist();
  function playlistLikeButton(playlist) {
    const label=playlist.liked ? "Убрать из избранного" : "Добавить в избранное";
    return icon("playlist-like",playlist.liked ? "heart" : "heartOutline",label,"rr-feedback "+(playlist.liked ? "rr-on" : ""),
      `data-id="${escape(playlist.id)}" aria-pressed="${Boolean(playlist.liked)}"`);
  }
  function playlistFavoriteButton(playlist) {
    const label=playlist.liked ? "В избранном" : "В избранное";
    return button("playlist-like",withIcon(playlist.liked ? "heart" : "heartOutline",label),playlist.liked ? "rr-on" : "",
      `data-id="${escape(playlist.id)}" aria-pressed="${Boolean(playlist.liked)}"`);
  }
  function playlistRow(playlist) {
    return `<div class="rr-row rr-playlist-row">${button("open-playlist",
      `<span class="rr-lead">${playlistCover(playlist)}</span><span class="rr-copy"><span data-original>${escape(playlist.title)}</span>
        <span class="rr-muted">Автор: ${escape(playlist.author_name || "—")}</span><span class="rr-muted">${escape(playlistStats(playlist))}</span></span>`,
      "rr-track",`data-id="${escape(playlist.id)}"`)}
      <div class="rr-row-actions">${playlistLikeButton(playlist)}</div></div>`;
  }
  function minePlaylistRow(playlist) {
    const status=playlist.is_public ? "Публичный" : "Личный";
    const author=playlist.is_public ? `<span class="rr-muted">Автор: ${escape(playlist.author_name || "—")}</span>` : "";
    return `<div class="rr-row rr-playlist-row">${button("open-playlist",
      `<span class="rr-lead">${playlistCover(playlist)}</span><span class="rr-copy"><span data-original>${escape(playlist.title)}</span>
        <span class="rr-muted">${escape(status)} · ${escape(playlistStats(playlist))}</span>${author}</span>`,
      "rr-track",`data-id="${escape(playlist.id)}"`)}
      <div class="rr-row-actions">${icon("playlist-menu","more","Меню плейлиста","",`data-id="${escape(playlist.id)}"`)}</div></div>`;
  }
  function playlistTrackRow(track,index,total,owner) {
    const playing=isPlayingTrack(track);
    const controls=owner
      ? button("playlist-track-up","↑","rr-icon rr-arrow",`aria-label="Поднять выше" data-index="${index}" ${index===0 ? "disabled" : ""}`)
        +button("playlist-track-down","↓","rr-icon rr-arrow",`aria-label="Опустить ниже" data-index="${index}" ${index===total-1 ? "disabled" : ""}`)
        +icon("track-menu","more","Действия с треком","",`data-id="${track.id}"`)
      : rowFeedback(track.id)+icon("track-menu","more","Действия с треком","",`data-id="${track.id}"`);
    return `<div class="rr-row ${playing ? "rr-current-row" : ""}" ${playing ? 'aria-current="true"' : ""}>
      ${button("play-track",`<span class="rr-lead">${artwork(track)}</span><span class="rr-copy" data-original><span>${escape(track.title)}</span>
        <span class="rr-muted">${escape(detailsOf(track))}</span></span><span class="rr-time">${trackTime(track)}</span>`,"rr-track",`data-id="${track.id}" title="${escape(track.title)}"`)}
      <div class="rr-row-actions">${controls}</div></div>`;
  }
  function playlistDetail(playlist,context) {
    const own=Boolean(playlist.mine || minePlaylist(playlist.id));
    const isPublic=Boolean(playlist.is_public);
    const tracks=playlist.tracks || [];
    const backLabel=context==="library" ? "← Плейлисты" : context==="search" ? "← Поиск" : "← Сообщество";
    return `<div class="rr-stack">
      <div class="rr-between"><h3 data-original>${escape(playlist.title)}</h3>${button("close-playlist",backLabel,"rr-chip")}</div>
      ${isPublic ? `<p class="rr-muted">Автор: ${escape(playlist.author_name || "—")}</p>` : own ? `<p class="rr-muted">Личный плейлист</p>` : ""}
      ${playlist.description ? `<p class="rr-playlist-desc">${escape(playlist.description)}</p>` : ""}
      <p class="rr-muted">${escape(playlistStats(playlist))}</p>
      <div class="rr-flex">${button("play-playlist",withIcon("play","Слушать всё"),"rr-primary",tracks.length ? "" : "disabled")}
        ${isPublic ? playlistFavoriteButton(playlist) : ""}
        ${own ? button("playlist-menu","Управление","rr-chip",`data-id="${escape(playlist.id)}"`) : ""}</div>
      ${!own && isPublic ? `<div class="rr-flex">${button("playlist-report","Пожаловаться","rr-chip",`data-id="${escape(playlist.id)}"`)}</div>` : ""}
      ${tracks.length ? `<div class="rr-list">${tracks.map((track,index) => playlistTrackRow(track,index,tracks.length,own)).join("")}</div>` : empty("В плейлисте пока нет треков")}
    </div>`;
  }
  function playlistPanel() {
    if (state.communityLoading && !state.community.length) return loading("Загрузка плейлистов…");
    if (state.communityError && !state.community.length) return empty(playlistErrorText(state.communityError))+button("refresh-playlists","Повторить","rr-chip");
    const playlist=selectedPlaylist();
    if (playlist) return playlistDetail(playlist,"home");
    if (!state.community.length) return empty("Плейлисты сообщества пока не загружены");
    return `<div class="rr-list">${sortedCommunity().map(playlistRow).join("")}</div>`;
  }
  function libraryPlaylistPanel() {
    const tabs=`<div class="rr-flex rr-playlist-tabs">${chip("playlist-lib-tab",withIcon("queue","Мои плейлисты"),state.playlistTab==="mine",'data-kind="mine"')}${chip("playlist-lib-tab",withIcon("heart","Избранные плейлисты"),state.playlistTab==="favorites",'data-kind="favorites"')}</div>`;
    const playlist=state.playlist ? librarySelectedPlaylist() : null;
    if (playlist) return `<div class="rr-stack">${tabs}${playlistDetail(playlist,"library")}</div>`;
    if (state.playlistTab==="favorites") {
      if (state.communityLoading && !state.community.length) return `<div class="rr-stack">${tabs}${loading("Загрузка плейлистов…")}</div>`;
      if (state.communityError && !state.community.length) return `<div class="rr-stack">${tabs}${empty(playlistErrorText(state.communityError))+button("refresh-playlists","Повторить","rr-chip")}</div>`;
      const favorites=sortedCommunity().filter(item=>item.liked);
      return `<div class="rr-stack">${tabs}${favorites.length ? `<div class="rr-list">${favorites.map(playlistRow).join("")}</div>` : empty("Здесь появятся избранные плейлисты")}</div>`;
    }
    if (state.mineLoading && !state.mine.length) return `<div class="rr-stack">${tabs}${loading("Загрузка плейлистов…")}</div>`;
    if (state.mineError && !state.mine.length) return `<div class="rr-stack">${tabs}${empty(playlistErrorText(state.mineError))+button("refresh-mine","Повторить","rr-chip")}</div>`;
    return `<div class="rr-stack">${tabs}${button("playlist-create","Добавить плейлист","rr-primary")}
      ${state.mine.length ? `<div class="rr-list">${state.mine.map(minePlaylistRow).join("")}</div>` : empty("Здесь появятся ваши плейлисты")}</div>`;
  }
  const activeList = () => {
    if (state.game) return gameTracks();
    if (state.page === "search") return searchFeed.rows;
    if (state.page === "tops") return chartTracks();
    if (state.page === "platforms" && state.browse) return chartTracks(state.browse);
    if (state.page === "library" && (state.library==="liked" || state.library==="saved")) return [...state[state.library]].map(id => byId.get(id));
    return [];
  };
  const screens = {
    radio() {
      if (beta && !beta.complete) {
        if (beta.step==="platforms") {
          const rows=platformEntries.map(([id,name])=>{
            const ready=beta.available.includes(id);
            return `<label class="rr-control"><span>${escape(name)}${ready?"":" · нет в каталоге рекомендаций"}</span><input type="checkbox" data-beta-platform="${id}" ${beta.preferred.has(id)?"checked":""}${ready?"":" disabled"}></label>`;
          }).join("");
          return `<div class="rr-stack"><h2>Любимые платформы</h2><p>Можно отметить несколько. Без отметок покажем игры со всех доступных платформ.</p><p class="rr-muted">Отметить можно платформы с готовым каталогом рекомендаций. Остальные доступны во вкладке «Платформы».</p>${rows}${button("beta-games","Перейти к играм","rr-primary")}</div>`;
        }
        const selected=[...beta.selected];
        const gameLabel=g=>`<span class="rr-beta-title" data-original>${scrollingText(beta.games[g])}</span><small>${escape(platforms[beta.gamePlatforms[g]])}</small>`;
        const choices=beta.batch.map(g=>`<label class="rr-beta-game"><input type="checkbox" data-beta-game="${g}" ${selected.includes(g)?"checked":""}>${gameLabel(g)}</label>`).join("");
        return `<div class="rr-stack"><h2>Любимые игры</h2>
          ${button("beta-edit","← К платформам","rr-chip")}<p>Для начала хватит одной игры. Выбери около пяти, если хочешь более разнообразную подборку.</p>
          ${button("beta-finish",selected.length ? "Начать слушать" : "Пропустить и включить радио","rr-primary")}
          <div>${choices}</div>${button("beta-next","Другие игры")}
          <h3>Выбрано игр: ${selected.length}</h3><div>${selected.map(g=>button("beta-remove",`<span aria-hidden="true">×</span>`+gameLabel(g),"rr-beta-game",`data-game="${g}" aria-label="Убрать ${escape(beta.games[g])} (${platforms[beta.gamePlatforms[g]]})"`)).join("")}</div></div>`;
      }
      const selected = state.platformMode==="selected";
      const count = state.platforms.size;
      const chart = radioChart();
      const rows=homeTracks();
      const isChart=state.home==="top";
      const isPlaylists=state.home==="playlists";
      const model=homeFeeds.get(state.home);
      const status=isChart ? feedStatus(topFeeds.get(chart),"top",chart)
        : model ? (playerReady ? feedStatus(model,"home") : loading("Подбираем треки…")) : "";
      const title=isChart ? chartTitle(chart) : (homeChoices.find(([key]) => key===state.home) || homeChoices[0])[1];
      const busy=state.startingStation;
      const activeRadio=radioActive();
      const shortcut=isChart ? button("open-top","Все топы →","rr-chip",`data-platform="${chart}"`)
        : isPlaylists ? `<div class="rr-flex rr-community-tools">${button("refresh-playlists","Обновить","rr-chip",state.communityLoading ? "disabled" : "")}${icon("community-sort","sort","Сортировка: "+communitySortLabel(),"rr-sort",`data-sort="${state.communitySort}"`)}</div>`
        : model ? (model.page ? button("refresh-home","Обновить","rr-chip",model.loading ? "disabled" : "") : "")
        : button("open-likes","Медиатека →","rr-chip");
      return `<div class="rr-stack">${visualizer()}
        <p class="rr-muted">Саундтреки с Vizzed</p>
        <div class="rr-platform-mode">${chip("all-platforms","Все платформы",!selected)}
          ${chip("platform-picker",`Выбранные платформы${count ? `<span class="rr-platform-count" aria-hidden="true">${count}</span><span class="rr-sr"> · выбрано ${count}</span>` : ""}`,selected)}</div>
        ${button("start-radio",busy ? pacman : withIcon(activeRadio && state.wantsPlay ? "pause" : "play","Слушать радио"),
          "rr-full"+(busy ? " rr-busy" : ""),`aria-label="Слушать радио" aria-pressed="${activeRadio && state.wantsPlay}" ${busy ? 'disabled aria-busy="true"' : ""}`)}
        ${beta && state.indexDownloading ? indexProgressBlock() : ""}
        <div class="rr-between"><h3>${button("open-select",`<span>${escape(title)}</span><span aria-hidden="true">▾</span>`,
          "rr-home-choice",selectorAttributes("home"))}</h3>${shortcut}</div>
        ${isPlaylists ? playlistPanel() : rows.length ? (state.home==="games" ? games(rows,true) : list(rows,isChart))+(model ? status : "")
          : status || empty(state.home==="liked" ? "Здесь появятся понравившиеся треки" : state.home==="games" ? "Игры не найдены" : "Треки не найдены")}</div>`;
    },
    search() {
      const playlists=state.searchType==="playlists";
      const placeholder=playlists ? "Название, автор или трек" : state.searchType==="composer" ? "Например, Koji Kondo" : "Например, Chrono Trigger";
      const ariaLabel=playlists ? "Поиск плейлистов по названию, автору и трекам" : "Поиск игр, треков и композиторов";
      return `<div class="rr-stack"><input id="rr-query" class="rr-full" type="search" maxlength="200" aria-label="${ariaLabel}" placeholder="${placeholder}" value="${escape(state.query)}">
        ${playlists ? "" : selectorRow("searchPlatform")}
        <div class="rr-flex">${chip("search-type","Треки",state.searchType==="tracks",'data-kind="tracks"')}${chip("search-type","Игры",state.searchType==="games",'data-kind="games"')}${chip("search-type","Композиторы",state.searchType==="composer",'data-kind="composer"')}${chip("search-type","Плейлисты",playlists,'data-kind="playlists"')}</div>
        <div class="rr-results" aria-live="polite">${searchResults()}</div></div>`;
    },
    platforms() {
      if (state.browse) {
        const rows = activeList();
        const model = topFeeds.get(state.browse);
        return `<div class="rr-stack">${heading(platforms[state.browse])}
          <div class="rr-flex">${button("single-radio",withIcon("play","Радио платформы"),"rr-primary")}${button("open-top",withIcon("star","Топ треков"),"",`data-platform="${state.browse}"`)}</div>
          ${rows.length ? `<h3>Игры</h3><div class="rr-scroll-list">${games(rows)}</div><h3>Треки</h3><div class="rr-scroll-list">${list(rows)}</div>` : ""}
          ${feedStatus(model,"top",state.browse) || (rows.length ? "" : empty("Треки не найдены"))}</div>`;
      }
      const entries = state.showAllPlatforms || beta ? platformEntries : platformEntries.slice(0,12);
      return `<div class="rr-stack"><div class="rr-platform-grid">${entries.map(([key,name]) => button("browse-platform",platformArt(key)+escape(name),"",`data-platform="${key}"`)).join("")}</div>
        ${state.showAllPlatforms || beta ? "" : button("more-platforms","Все платформы · "+platformEntries.length,"rr-platform-more")}</div>`;
    },
    tops() {
      const rows=chartTracks();
      const status=feedStatus(topFeeds.get(state.chart),"top",state.chart);
      return `<div class="rr-stack">
        ${selectorRow("chart")}
        <div class="rr-between"><span class="rr-muted">Лучшие на Vizzed</span>${button("play-top",withIcon("play","Слушать топ"),"rr-primary",chartTracks().length ? "" : "disabled")}</div>
        ${rows.length ? list(rows,true) : status ? "" : empty("Треки не найдены")}${status}</div>`;
    },
    library() {
      const saved = state.library==="saved";
      const rows = activeList();
      const gameRows=[...[...state.liked,...state.saved].map(id=>byId.get(id)),...state.likedGames.values(),...state.dislikedGames.values()];
      return `<div class="rr-stack"><div class="rr-flex">
        ${chip("library-tab",withIcon("heart","Лайки"),state.library==="liked",'data-kind="liked"')}
        ${chip("library-tab",withIcon("download","Загрузки"),saved,'data-kind="saved"')}
        ${chip("library-tab",withIcon("gamepad","Игры"),state.library==="games",'data-kind="games"')}
        ${chip("library-tab",withIcon("queue","Плейлисты"),state.library==="playlists",'data-kind="playlists"')}</div>
        ${saved ? `<p class="rr-muted">Доступно офлайн · ${escape(state.downloadFolder)}</p>
          ${state.folderAccess ? "" : button("choose-folder","Открыть доступ ко всей папке","rr-chip")}` : ""}
        ${state.library==="playlists" ? libraryPlaylistPanel() :
          state.library==="games" ? games(gameRows) :
          rows.length ? button("play-library",withIcon("play","Слушать всё"),"rr-primary") + list(rows) : empty(saved ? "Здесь появятся скачанные треки" : "Здесь появятся понравившиеся треки")}</div>`;
    },
    settings() {
      return `<div class="rr-stack"><h3>Воспроизведение</h3>
        <label class="rr-control"><span>Отсеивать короткие треки<br><span class="rr-muted">Радио и подборки на главной</span></span><input type="checkbox" id="rr-short" ${state.short ? "checked" : ""}></label>
        ${state.short ? `<label class="rr-control"><span>Минимальная длина, сек.</span><input type="number" inputmode="numeric" id="rr-short-seconds" min="1" max="3600" value="${state.shortSeconds}"></label>` : ""}
        ${selectorRow("sleep",state.deadline ? `<small data-timer>${formatTimer()}</small>` : "")}
        ${state.sleepMinutes ? `<label class="rr-control"><span>Сбрасывать таймер при движении</span><input type="checkbox" id="rr-sleep-motion" ${state.sleepResetOnMotion ? "checked" : ""}></label>` : ""}
        ${beta ? `<h3>Рекомендации</h3>
        <div class="rr-control"><span>Загрузить базу рекомендаций<br><small data-index-status>${escape(indexStatusText())}</small></span>${button("download-index","Загрузить","rr-chip",state.indexDownloading ? "disabled" : "")}</div>
        ${state.indexDownloading ? indexProgressBlock() : ""}` : ""}
        <h3>Интерфейс</h3>
        ${selectorRow("home")}
        ${beta ? button("beta-edit","Изменить любимые игры","rr-control") : ""}
        ${selectorRow("effect")}
        <label class="rr-control"><span>Включить обложки альбомов</span><input type="checkbox" id="rr-covers" ${state.covers ? "checked" : ""}></label>
        ${selectorRow("language")}
        ${beta ? `<label class="rr-control"><span>Интересные факты</span><input type="checkbox" id="rr-facts" ${state.factsEnabled ? "checked" : ""}></label>` : ""}
        <h3>Плейлисты</h3>
        <div class="rr-control rr-author-control"><label for="rr-author-name"><span>Имя автора<br><small>Уникальное имя для публичных плейлистов</small></span></label>
          <input type="text" id="rr-author-name" maxlength="40" placeholder="Ваше имя" value="${escape(state.authorName || "")}" autocomplete="off"></div>
        <h3>Хранилище</h3>
        <label class="rr-control"><span>Автозагрузка понравившихся песен<br><span class="rr-muted">Сохранять текущий трек с лайком во время воспроизведения</span></span><input type="checkbox" id="rr-auto-download" ${state.autoDownload ? "checked" : ""}></label>
        ${button("choose-folder",`<span>Папка загрузок<br><small data-original>${escape(state.downloadFolder)}</small></span><span aria-hidden="true">›</span>`,"rr-control rr-folder")}
        ${state.customFolder ? button("default-folder","Вернуть стандартную папку","rr-folder-reset") : ""}</div>`;
    },
    player() {
      const track = current();
      if (!track) return empty("Очередь пуста");
      const repeat = state.repeat !== "off";
      const saved = state.saved.has(track.id);
      const liked = state.liked.has(track.id);
      const disliked = state.disliked.has(track.id);
      const pending = state.pendingDownloads.has(track.id);
      const playLabel = state.wantsPlay ? "Пауза" : "Воспроизвести";
      const duration = state.duration || track.seconds;
      return `${button("toggle-play",coverContent(track),"rr-cover",`data-gesture="cover" aria-label="${playLabel}"`)}
        <div class="rr-now"><h2 class="rr-player-title" data-original>${scrollingText(track.title)}</h2>
          <p class="rr-muted rr-player-details" data-original>${scrollingText(playerDetails(track))}</p></div>
        <input type="range" class="rr-seek" min="0" max="${duration}" value="${state.position}" aria-label="Позиция воспроизведения">
        <div class="rr-between rr-time"><span data-position>${time(state.position)}</span><span data-duration>${time(duration)}</span></div>
        <div class="rr-player-controls"><div class="rr-transport">
          ${icon("shuffle","shuffle","Перемешивание",state.shuffle ? "rr-on" : "",`aria-pressed="${state.shuffle}"`)}
          ${icon("prev","prev","Предыдущий трек")}${playIcon("rr-primary")}
          ${icon("next","next","Следующий трек")}${icon("repeat","repeat","Повтор · "+repeatLabels[state.repeat],repeat ? "rr-on" : "",`aria-pressed="${repeat}"`,state.repeat==="one" ? '<span class="rr-repeat-mark" aria-hidden="true">1</span>' : "")}
        </div>
        <div class="rr-actions">
          ${button("like",pixel(liked ? "heart" : "heartOutline")+(liked ? "В лайках" : "Лайк"),liked ? "rr-on" : "",`aria-pressed="${liked}"`)}
          ${button("dislike",pixel("heartSlash")+"Дизлайк",disliked ? "rr-rejected" : "",`aria-pressed="${disliked}"`)}
          ${saved || track.audio ? button(saved ? "delete-prompt" : "save",
            pending ? pacman : pixel(saved ? "trash" : "download")+(saved ? "Удалить" : "Скачать"),
            pending ? "rr-busy" : saved ? "rr-on" : "",
            pending ? `disabled aria-busy="true" aria-label="${saved ? "Удалить" : "Скачать"}"` : "") : ""}
        </div></div>${screens.queue()}`;
    },
    queue() {
      if (!current()) return empty("Очередь пуста");
      const history=state.history.length ? `<h3>Недавно играли</h3><div class="rr-list rr-history">
        ${state.history.map(slot => {
          const previous=byId.get(state.queue[slot]);
          if (!previous) return "";
          return `<div class="rr-row">${button("jump",queueCopy(previous),"rr-track",`data-index="${slot}"`)}
          <div class="rr-row-actions">${rowFeedback(previous.id)}${icon("track-menu","more","Действия с треком","",`data-id="${previous.id}"`)}</div></div>`;
        }).join("")}</div>` : "";
      const track=current();
      const currentRow=`<div class="rr-row rr-current-row"><div class="rr-track">${queueCopy(track)}</div>
          <div class="rr-row-actions">${rowFeedback(track.id)}${icon("track-menu","more","Действия с треком","",`data-id="${track.id}"`)}</div></div>`;
      const intro=state.factEntry;
      const talking=intro?.active && intro.slot===state.index && intro.trackId===track.id;
      const more=state.radio && state.loadingRadio ? loading("Подбираем треки…")
        : state.radio && !state.recommendationQueue && !state.betaRadio && (!state.gameQueue || state.moreGames) && state.upcoming.length<48
          ? button("more-radio","Показать ещё","rr-full") : "";
      return `<section class="rr-inline-queue" aria-label="Очередь">
        ${history}<h3>Сейчас играет</h3>${talking ? factRow(intro) : currentRow}<h3>Далее</h3>${talking ? currentRow : ""}
        ${state.upcoming.length ? `<div class="rr-list">${state.upcoming.map(slot => {
          const track = byId.get(state.queue[slot]);
          if (!track) return "";
          const before=intro && !intro.active && intro.slot===slot && intro.trackId===track.id ? factRow(intro) : "";
          const preload=slot===state.upcoming[0] ? {loading:"Предзагрузка…",ready:"Готов к воспроизведению",failed:"Предзагрузка не удалась"}[state.preloadStatus] : "";
          return `${before}<div class="rr-row">${button("jump",queueCopy(track,preload),"rr-track",`data-index="${slot}"`)}
          <div class="rr-row-actions">${rowFeedback(track.id)}${icon("queue-menu","more","Порядок в очереди","",`data-index="${slot}"`)}</div></div>`;
        }).join("")}</div>` : more || talking ? "" : empty("Очередь закончилась")}${more}</section>`;
    }
  };
  function factRow(entry) {
    const labels={loading:"Ищем факт…",missing:"Нет нового факта для этой игры",network:"Источник фактов недоступен",
      voiceUnavailable:"Голос для выбранного языка недоступен"};
    return `<div class="rr-fact-row"><strong>Интересный факт</strong>
      ${entry.text ? `<span data-original>${escape(entry.text)}</span>` : ""}
      ${labels[entry.status] ? `<small>${labels[entry.status]}</small>` : ""}</div>`;
  }
  function queueCopy(track,preload="") {
    return `${artwork(track)}<span class="rr-copy" data-original><span>${escape(track.title)}</span><span class="rr-muted">${escape(detailsOf(track))}</span>${preload ? `<span class="rr-muted">${escape(t(preload))}</span>` : ""}</span><span class="rr-time">${trackTime(track)}</span>`;
  }
  function coverContent(track) {
    return `${state.covers ? artwork(track,"") : ""}<span class="rr-cover-effect ${state.covers ? "" : "rr-cover-only"}">
      ${state.effect==="none" ? (state.covers ? "" : pixel("radio")) : canvas(state.effect)}</span>
      ${state.buffering ? loading("Буферизация…","rr-cover-loading") : ""}
      <span class="rr-effect-name" aria-live="polite"></span>`;
  }
  function fitPlayerTitle(title) {
    const text=title.querySelector(".rr-title-strip > span");
    const width=text.getBoundingClientRect().width;
    title.classList.toggle("rr-title-overflow",width>title.clientWidth+0.5);
    title.style.setProperty("--rr-title-duration",`${(width+32)/42}s`);
  }
  function playlistSearchResults() {
    const query=state.query.trim().toLocaleLowerCase();
    if (state.playlist) {
      const selected=selectedPlaylist();
      if (selected) return playlistDetail(selected,"search");
    }
    if (state.communityLoading && !state.community.length) return loading("Загрузка плейлистов…");
    if (state.communityError && !state.community.length) return empty(playlistErrorText(state.communityError))+button("refresh-playlists","Повторить","rr-chip");
    const found=query ? sortedCommunity().filter(playlist => {
      const title=String(playlist.title || "").toLocaleLowerCase();
      const author=String(playlist.author_name || "").toLocaleLowerCase();
      if (title.includes(query) || author.includes(query)) return true;
      return (playlist.tracks || []).some(track => String(track.title || "").toLocaleLowerCase().includes(query));
    }) : sortedCommunity();
    if (!found.length) return state.communityLoaded ? empty(query ? "Плейлисты не найдены" : "Плейлистов пока нет") : loading("Загрузка плейлистов…");
    return `<div class="rr-list">${found.map(playlistRow).join("")}</div>`;
  }
  function searchResults() {
    if (!state.game && state.searchType==="playlists") return playlistSearchResults();
    if (!state.query.trim()) return "";
    const rows=searchFeed.rows;
    const body=rows.length || (!searchFeed.loading && !searchFeed.error && searchFeed.page)
      ? (state.searchType==="games" ? games(rows) : list(rows)) : "";
    return body+feedStatus(searchFeed,"search");
  }
  function gameScreen() {
    const rows=gameTracks();
    return `<div class="rr-stack"><h2 data-original>${escape(state.game.game)}</h2><p class="rr-muted">${platforms[state.game.platform]}</p>
      <div class="rr-game-feedback">${gameFeedback(state.game)}</div>
      ${button("play-game",withIcon("play","Слушать саундтрек"),"rr-primary",rows.length ? "" : "disabled")}
      ${rows.length ? list(rows) : ""}${feedStatus(searchFeed,"search")}</div>`;
  }
  function render() {
    if (state.page==="radio" && !state.game) loadHome();
    if (state.page==="library" && state.library==="playlists" && !state.game) {
      if (state.playlistTab==="favorites") loadCommunity();
      else loadMine();
    }
    if (state.page==="search" && state.searchType==="playlists" && !state.game) loadCommunity();
    if (state.page==="tops") loadTop(state.chart);
    if (state.page==="platforms" && state.browse && !state.game) loadTop(state.browse);
    const playerOpen = state.page==="player";
    const pageKey=`${state.page}:${state.browse}:${state.game?.id || ""}`;
    const keepScroll=pageKey===previousPageKey;
    if (!playerOpen) previousPageKey=pageKey;
    const scroll=main.scrollTop;
    const focusId=document.activeElement?.id;
    document.documentElement.lang=state.language;
    header.parentElement.querySelector(".rr-player-panel").setAttribute("aria-label",t("Плеер"));
    const wasExpanded = playerPanel.classList.contains("rr-expanded");
    playerButtonsSize.disconnect();
    playerTitleSize.disconnect();
    playerPanel.classList.toggle("rr-expanded",playerOpen);
    const choosing=state.sheet?.kind==="select";
    playerPanel.inert=!playerOpen || choosing;
    playerPanel.setAttribute("aria-hidden",String(!playerOpen));
    for (const region of [header,main,footer]) region.inert=playerOpen || Boolean(state.fullEffect) || choosing;
    if (playerOpen) {
      const playerScroll=playerPanel.querySelector(".rr-player-body")?.scrollTop || 0;
      const previousStrips=wasExpanded ? [...playerPanel.querySelectorAll(".rr-title-strip")] : [];
      const stripTimes=previousStrips.map(strip=>strip.getAnimations()[0]?.currentTime);
      playerPanel.innerHTML=`<header class="rr-header rr-player-head" data-gesture="player">
        <span class="rr-grab" aria-hidden="true"></span>
        ${icon("back","back","Свернуть плеер")}
        <h1 class="rr-headline">Плеер</h1>
        ${icon("open-select","moon","Таймер сна","rr-timer-icon "+(state.deadline ? "rr-on" : ""),selectorAttributes("sleep"),
          state.deadline ? `<span class="rr-timer-minutes" data-timer-minutes>${timerMinutes()}</span>` : "")}
      </header><div class="rr-player-body">${screens.player()}</div>`;
      const body=playerPanel.querySelector(".rr-player-body");
      const buttons=body.querySelector(".rr-player-controls");
      if (buttons) playerButtonsSize.observe(buttons);
      if (wasExpanded) body.scrollTop=playerScroll;
      localize(playerPanel);
      body.querySelectorAll(".rr-player-title,.rr-player-details").forEach((title,index) => {
        fitPlayerTitle(title);
        const strip=title.firstElementChild;
        if (stripTimes[index]!=null && strip.firstElementChild.textContent===previousStrips[index].firstElementChild.textContent) {
          const animation=strip.getAnimations()[0];
          if (animation) animation.currentTime=stripTimes[index];
        }
        playerTitleSize.observe(title);
      });
      renderSheet();
      syncVisual();
      if (!state.sheet && (!wasExpanded || !playerPanel.contains(document.activeElement))) {
        playerPanel.querySelector(".rr-player-head button").focus({preventScroll:true});
      }
      return;
    }
    const details = state.page==="settings";
    const back = details || state.game || (state.page==="platforms" && state.browse);
    const tabTitle = !details && !state.game && !(state.page==="platforms" && state.browse);
    const title = state.page==="tops" ? chartTitle(state.chart) : headings[state.page];
    header.innerHTML = `${back ? icon("back","back","Назад") : ""}${state.page==="radio" ? `<span class="rr-brand">${pixel("radio")} RetroRadio</span>` : `<h1 class="rr-headline ${tabTitle ? "rr-tab-title" : ""}">${escape(title)}</h1>`}
      ${details ? icon("info","info","О приложении","rr-settings") : icon("settings","settings","Настройки","rr-settings")}`;
    const search=focusId==="rr-query" && state.page==="search" && !state.game ? document.activeElement : null;
    const content=state.game && !details ? gameScreen() : screens[state.page]();
    if (search && main.contains(search)) {
      const template=document.createElement("template");
      template.innerHTML=content;
      const input=template.content.querySelector("#rr-query");
      search.setAttribute("aria-label",input.getAttribute("aria-label"));
      search.placeholder=input.placeholder;
      if (search.value!==input.value) search.value=input.value;
      while (search.nextElementSibling) search.nextElementSibling.remove();
      search.after(...[...input.parentElement.children].slice(1));
    } else main.innerHTML=content;
    for (const title of main.querySelectorAll(".rr-beta-title")) {
      fitPlayerTitle(title);
      playerTitleSize.observe(title);
    }
    main.scrollTop=keepScroll ? scroll : 0;
    const track=current();
    footer.innerHTML = details ? "" : `${track ? `<div class="rr-mini">
      ${button("open-player",`${artwork(track)}<span class="rr-copy" data-original><span>${escape(track.title)}</span><span class="rr-muted">${escape(detailsOf(track))}</span></span>`,"rr-track")}
      ${icon("prev","prev","Предыдущий трек")}${playIcon()}${icon("next","next","Следующий трек")}</div>` : ""}
      <nav class="rr-nav" aria-label="Разделы">${tabs.map(([key,symbol,label]) => button("nav",pixel(symbol)+label,"",`data-page="${key}" ${key===state.page ? 'aria-current="page"' : ""}`)).join("")}</nav>`;
    renderSheet();
    localize(header);
    localize(main);
    localize(footer);
    syncVisual();
    if (wasExpanded) footer.querySelector('[data-action="open-player"]')?.focus({preventScroll:true});
  }
  function renderSheet() {
    overlay.hidden = !state.sheet;
    if (!state.sheet) { overlay.innerHTML=""; return; }
    let title, content;
    const {kind,id,index} = state.sheet;
    if (kind==="select") {
      const [label,value,items]=selectors[id]();
      title=label;
      content=`<div class="rr-pick-list rr-choice-list">${items.map(([key,name]) =>
        chip("choose-option",escape(name),key===value,`data-value="${escape(key)}"`)).join("")}</div>`;
    } else if (kind==="community-sort") {
      title="Сортировка плейлистов";
      content=`<div class="rr-pick-list rr-choice-list">${communitySortChoices.map(([key,name]) =>
        button("community-sort-option",escape(name),"rr-chip",`data-value="${escape(key)}" aria-pressed="${state.communitySort===key}"`)).join("")}</div>`;
    } else if (kind==="platforms") {
      title="Платформы для радио";
      content='<input type="search" class="rr-full" id="rr-pick-search" aria-label="Найти платформу" placeholder="Найти платформу">'
        +`<div class="rr-pick-list">${platformChoices("")}</div>`
        +button("apply-platforms",platformApplyLabel(),"rr-primary");
    } else if (kind==="radio-prompt") {
      title="База рекомендаций";
      content=`<p>Для лучшей подборки музыки загрузите базу рекомендаций ~50 МБ. В дальнейшем это можно сделать в настройках.</p>
        <div class="rr-confirm">
          ${button("radio-prompt-skip","Пропустить")}
          ${button("radio-prompt-download","Загрузить","rr-primary")}
        </div>`;
    } else if (kind==="info") {
      title="О приложении";
      content=`<p><strong>RetroRadio ${escape(state.version)}</strong> · 2026</p>
        <p>Автор <strong>Duck Wader</strong></p><p>Помощник в разработке <strong>Codex (OpenAI)</strong></p>
        <p>Источник музыки</p>${button("open-source","Vizzed Video Game Music") }
        <p>Проект</p>${button("open-github","GitHub проекта")}
        <p>Визуализация <strong>Webamp · Wave.js · WMP Legacy Visualizers (MIT)</strong></p>`;
    } else if (kind==="playlist-menu") {
      title="Плейлист";
      const playlist=minePlaylist(id);
      if (!playlist) {
        content=empty("Плейлист не найден")+button("close-sheet","Закрыть");
      } else {
        content=`<p class="rr-muted" data-original>${escape(playlist.title)}</p>`
          +button("playlist-rename","Переименовать","",`data-id="${escape(playlist.id)}"`)
          +button("playlist-describe","Изменить описание","",`data-id="${escape(playlist.id)}"`)
          +(playlist.is_public
            ? button("playlist-unpublish","Сделать приватным","",`data-id="${escape(playlist.id)}"`)
            : button("playlist-publish","Сделать публичным","",`data-id="${escape(playlist.id)}"`))
          +button("playlist-delete-prompt","Удалить плейлист","",`data-id="${escape(playlist.id)}"`);
      }
    } else if (kind==="playlist-create") {
      title=state.sheet.trackId ? "Новый плейлист" : "Добавить плейлист";
      const track=state.sheet.trackId ? byId.get(state.sheet.trackId) : null;
      content=`${track ? `<p class="rr-muted" data-original>${escape(track.title)}</p><p class="rr-muted">Трек будет добавлен в новый плейлист.</p>`
          : `<p class="rr-muted">Плейлист будет храниться на этом устройстве, пока вы не сделаете его публичным.</p>`}
        <div class="rr-field"><label for="rr-playlist-title">Название</label><input type="text" id="rr-playlist-title" maxlength="80" data-playlist-field="title" placeholder="Например, Любимая музыка" value="${escape(state.playlistForm.title || "")}"></div>
        <div class="rr-field"><label for="rr-playlist-desc">Описание (необязательно)</label><textarea id="rr-playlist-desc" maxlength="500" data-playlist-field="description" placeholder="Пара слов о плейлисте">${escape(state.playlistForm.description || "")}</textarea></div>
        ${state.sheetError ? `<p class="rr-error">${escape(playlistErrorText(state.sheetError))}</p>` : ""}
        <div class="rr-confirm">${button("close-sheet","Отмена")}${button("playlist-create-submit","Создать","rr-primary")}</div>`;
    } else if (kind==="playlist-rename") {
      title="Переименовать плейлист";
      content=`<div class="rr-field"><label for="rr-playlist-rename">Название</label><input type="text" id="rr-playlist-rename" maxlength="80" data-playlist-field="title" value="${escape(state.playlistForm.title || "")}"></div>
        ${state.sheetError ? `<p class="rr-error">${escape(playlistErrorText(state.sheetError))}</p>` : ""}
        <div class="rr-confirm">${button("close-sheet","Отмена")}${button("playlist-rename-submit","Сохранить","rr-primary")}</div>`;
    } else if (kind==="playlist-describe") {
      title="Описание плейлиста";
      content=`<div class="rr-field"><label for="rr-playlist-description">Описание</label><textarea id="rr-playlist-description" maxlength="500" data-playlist-field="description" placeholder="Пара слов о плейлисте">${escape(state.playlistForm.description || "")}</textarea></div>
        ${state.sheetError ? `<p class="rr-error">${escape(playlistErrorText(state.sheetError))}</p>` : ""}
        <div class="rr-confirm">${button("close-sheet","Отмена")}${button("playlist-describe-submit","Сохранить","rr-primary")}</div>`;
    } else if (kind==="playlist-publish") {
      title="Публикация плейлиста";
      content=`<p>Плейлист появится в разделе «Плейлисты сообщества». В публичный плейлист можно добавлять только треки Vizzed.</p>
        <div class="rr-field"><label for="rr-playlist-author">Имя автора</label><input type="text" id="rr-playlist-author" maxlength="40" data-playlist-field="authorName" placeholder="Ваше имя" value="${escape(state.playlistForm.authorName || "")}"></div>
        ${state.sheetError ? `<p class="rr-error">${escape(playlistErrorText(state.sheetError))}</p>` : ""}
        <div class="rr-confirm">${button("close-sheet","Отмена")}${button("playlist-publish-submit","Опубликовать","rr-primary")}</div>`;
    } else if (kind==="playlist-unpublish") {
      title="Сделать плейлист приватным?";
      content=`<p>Плейлист будет удалён из сообщества. Лайки и публикация будут сброшены.</p>
        ${state.sheetError ? `<p class="rr-error">${escape(playlistErrorText(state.sheetError))}</p>` : ""}
        <div class="rr-confirm">${button("close-sheet","Отмена")}${button("playlist-unpublish-confirm","Сделать приватным","rr-primary")}</div>`;
    } else if (kind==="playlist-delete") {
      title="Удалить плейлист?";
      const playlist=minePlaylist(id);
      content=`<p class="rr-muted" data-original>${escape(playlist?.title || "")}</p>
        <p>Плейлист будет удалён с устройства.</p>${playlist?.is_public ? "<p>Он также будет удалён из сообщества.</p>" : ""}
        ${state.sheetError ? `<p class="rr-error">${escape(playlistErrorText(state.sheetError))}</p>` : ""}
        <div class="rr-confirm">${button("close-sheet","Отмена")}${button("playlist-delete-confirm","Удалить","rr-primary")}</div>`;
    } else if (kind==="playlist-pick") {
      title="Добавить в плейлист";
      const track=byId.get(state.sheet.trackId);
      let body;
      if (state.mineLoading && !state.mine.length) body=loading("Загрузка плейлистов…","rr-loading-compact");
      else if (state.mineError && !state.mine.length) body=empty(playlistErrorText(state.mineError))+button("refresh-mine","Повторить","rr-chip");
      else if (!state.mine.length) body=empty("Плейлистов пока нет");
      else body=`<div class="rr-pick-list">${state.mine.map(playlist => {
        const contains=(playlist.tracks || []).some(item => item.id===state.sheet.trackId);
        const blocked=playlist.is_public && !isVizzedTrack(track);
        const hint=contains ? "Уже в плейлисте" : blocked ? "Только треки Vizzed" : playlist.is_public ? "Публичный" : "Личный";
        return `<div class="rr-playlist-pick-row">${button("playlist-add-track",
          `<span><span data-original>${escape(playlist.title)}</span><small>${escape(hint)}</small></span><span aria-hidden="true">${contains ? "✓" : "+"}</span>`,
          "rr-control rr-playlist-pick",`data-id="${escape(playlist.id)}" ${contains || blocked ? "disabled" : ""}`)}
          ${icon("playlist-delete-prompt","trash","Удалить плейлист","rr-playlist-pick-delete",`data-id="${escape(playlist.id)}"`)}</div>`;
      }).join("")}</div>`;
      content=`${track ? `<p class="rr-muted" data-original>${escape(track.title)}</p>` : ""}${body}
        <div class="rr-confirm">${button("close-sheet","Закрыть")}${button("playlist-pick-create","Создать новый плейлист","rr-primary")}</div>`;
    } else if (kind==="playlist-report") {
      title="Жалоба на плейлист";
      content=`<p class="rr-muted">Жалоба будет отправлена модератору.</p>
        <div class="rr-field"><label for="rr-report-reason">Причина жалобы (необязательно)</label><textarea id="rr-report-reason" maxlength="300" data-playlist-field="reason" placeholder="Что не так с этим плейлистом?">${escape(state.playlistForm.reason || "")}</textarea></div>
        ${state.sheetError ? `<p class="rr-error">${escape(playlistErrorText(state.sheetError))}</p>` : ""}
        <div class="rr-confirm">${button("close-sheet","Отмена")}${button("playlist-report-submit","Отправить жалобу","rr-primary")}</div>`;
    } else if (kind==="delete") {
      title="Удалить скачанный трек?";
      const track=byId.get(id);
      content=`<p>Вы уверены, что хотите удалить «${escape(track.title)}» из загрузок?</p>
        <div class="rr-confirm">
          ${button("close-sheet","Нет","rr-primary")}
          ${button("confirm-delete",withIcon("trash","Да"),"",`data-id="${id}"`)}
        </div>`;
    } else if (kind==="queue") {
      title="Порядок в очереди";
      content=button("queue-up","Поднять","",`data-index="${index}" ${index<=state.index+1 ? "disabled" : ""}`)
        +button("queue-down","Опустить","",`data-index="${index}" ${index>=state.queue.length-1 ? "disabled" : ""}`)
        +button("queue-remove","Убрать из очереди","",`data-index="${index}"`)
        +soundtrackButton(byId.get(state.queue[index]));
    } else {
      title=byId.get(id).title;
      const ownerPlaylist=state.sheet.playlist ? minePlaylist(state.sheet.playlist) : null;
      const ownerTracks=ownerPlaylist?.tracks || [];
      const ownerIndex=ownerTracks.findIndex(track => track.id===id);
      const playlistControls=ownerIndex>=0 && ownerPlaylist
        ? `<h4 class="rr-sheet-heading">В плейлисте</h4>`
          +button("playlist-track-up","Поднять выше","",`data-index="${ownerIndex}" ${ownerIndex===0 ? "disabled" : ""}`)
          +button("playlist-track-down","Опустить ниже","",`data-index="${ownerIndex}" ${ownerIndex>=ownerTracks.length-1 ? "disabled" : ""}`)
          +button("playlist-track-remove","Убрать из плейлиста","",`data-id="${id}"`)
        : "";
      content=button("radio-by-track",withIcon("radio","Радио по треку"),"",`data-id="${id}"`)
        +button("play-next","Играть следующим","",`data-id="${id}"`)+button("enqueue","Добавить в очередь","",`data-id="${id}"`)
        +button("playlist-add-open",withIcon("queue","Добавить в плейлист"),"",`data-id="${id}"`)
        +soundtrackButton(byId.get(id))
        +button("like",state.liked.has(id) ? "Убрать лайк" : "Поставить лайк","",`data-id="${id}"`)
        +button("dislike",state.disliked.has(id) ? "Убрать дизлайк" : "Поставить дизлайк","",`data-id="${id}"`)
        +(state.saved.has(id)
          ? button("delete-prompt",withIcon("trash","Удалить из загрузок"),"",`data-id="${id}"`)
          : state.pendingDownloads.has(id) ? loading("Загрузка…","rr-loading-compact")
          : byId.get(id).audio ? button("save","Скачать","",`data-id="${id}"`) : "")
        +playlistControls;
    }
    overlay.innerHTML=`<section class="rr-sheet" role="dialog" aria-modal="true" aria-labelledby="rr-sheet-title">
      <div class="rr-between"><h3 id="rr-sheet-title" ${kind==="track" ? "data-original" : ""}>${escape(title)}</h3>${icon("close-sheet","close","Закрыть")}</div>${content}</section>`;
    localize(overlay);
  }
  const soundtrackButton = track => track?.platform && track.game ? button("open-soundtrack","Открыть весь саундтрек данной игры","",`data-id="${track.id}"`) : "";
  function platformChoices(query) {
    const found = platformEntries.filter(([key,name]) => `${key} ${name}`.toLowerCase().includes(query.trim().toLowerCase()));
    return found.length ? found.map(([key,name]) => `<label class="rr-control"><span>${escape(name)}</span><input type="checkbox" data-pick="${key}" ${state.draft.has(key) ? "checked" : ""}></label>`).join("") : empty("Платформы не найдены");
  }
  const platformApplyLabel = () => state.draft.size ? "Применить · "+state.draft.size : "Применить · все платформы";
  let toastTimeout;
  function notify(message) {
    clearTimeout(toastTimeout);
    toast.textContent=t(message);
    toast.hidden=false;
    toastTimeout=setTimeout(() => { toast.hidden=true; },1900);
  }
  function openPage(page) {
    if (!["settings","player"].includes(state.page)) state.from=state.page;
    state.page=page;
  }

  function setVisual(index) {
    state.visual=(index+homeEffects.length)%homeEffects.length;
    main.querySelector(".rr-visual-track").style.transform=`translateX(-${state.visual*100}%)`;
    main.querySelectorAll(".rr-visual-slide").forEach((slide,i) => slide.setAttribute("aria-hidden",String(i!==state.visual)));
    main.querySelectorAll(".rr-dot").forEach((dot,i) => dot.setAttribute("aria-pressed",String(i===state.visual)));
    showHomeHud();
    saveUi();
    syncVisual();
  }

  function showHomeHud() {
    main.querySelector(".rr-visual-hud").classList.add("is-visible");
    clearTimeout(homeHudTimer);
    homeHudTimer=setTimeout(() => {
      homeHudTimer=undefined;
      const hud=main.querySelector(".rr-visual-hud");
      if (hud?.contains(document.activeElement)) main.querySelector(".rr-visual-track").focus({preventScroll:true});
      hud?.classList.remove("is-visible");
    },2000);
  }

  function visibleCanvas() {
    if (state.fullEffect) return fullPanel.querySelector("canvas");
    if (state.page==="player") return playerPanel.querySelector("canvas");
    if (state.page==="radio" && !state.game && state.visual) return main.querySelector('.rr-visual-slide[aria-hidden="false"] canvas');
    return null;
  }
  function syncVisual() {
    const active=Boolean(visibleCanvas());
    if (active!==visualActive) {
      visualActive=active;
      send("visualActive",{enabled:active});
    }
  }
  function cyclePlayerEffect() {
    const index=effects.findIndex(effect => effect.id===state.effect);
    const effect=effects[(index+1)%effects.length];
    state.effect=effect.id;
    saveUi();
    const target=playerPanel.querySelector(".rr-cover");
    const stage=target.querySelector(".rr-cover-effect");
    stage.innerHTML=effect.id==="none" ? (state.covers ? "" : pixel("radio")) : canvas(effect.id);
    const label=target.querySelector(".rr-effect-name");
    label.textContent=t(effect.name);
    label.classList.add("is-visible");
    clearTimeout(effectNotice);
    effectNotice=setTimeout(() => label.classList.remove("is-visible"),2000);
    syncVisual();
  }
  function showFull(effect) {
    const wasFull=Boolean(state.fullEffect);
    state.fullEffect=effect;
    if (!effect) ambienceFill=false;
    resetPinch();
    clearTimeout(fullHudTimer);
    fullHudKey="";
    fullPanel.hidden=!effect;
    fullPanel.innerHTML=effect ? `<div class="rr-full-stage${ambienceFill ? " rr-ambience-fill" : ""}" data-gesture="full">${canvas(effect)}</div>
      <div class="rr-full-loading" hidden>${loading("Буферизация…")}</div>
      <div class="rr-full-hud" inert>
        <header><span>${escape(effects.find(item => item.id===effect).name)}</span>${icon("close-visual","close","Выйти из полноэкранного режима")}</header>
        <div class="rr-full-controls"></div>
      </div>` : "";
    for (const region of [header,main,footer]) region.inert=Boolean(effect);
    localize(fullPanel);
    if (wasFull!==Boolean(effect)) send("fullscreen",{enabled:Boolean(effect)});
    if (effect) showFullHud();
    syncVisual();
  }

  function updateFullControls() {
    if (!state.fullEffect) return;
    fullPanel.querySelector(".rr-full-loading").hidden=!state.buffering;
    const track=current();
    const key=[track?.id,state.wantsPlay,state.language].join("|");
    if (key===fullHudKey) return;
    fullHudKey=key;
    const controls=fullPanel.querySelector(".rr-full-controls");
    controls.innerHTML=track ? `<div class="rr-full-title"><strong data-original>${escape(track.title)}</strong>
      <span class="rr-muted" data-original>${escape(detailsOf(track))}</span></div>
      <div class="rr-full-transport">
        ${icon("prev","prev","Предыдущий трек")}${playIcon("rr-primary")}${icon("next","next","Следующий трек")}
      </div>` : "";
    localize(controls);
  }

  function showFullHud() {
    const hud=fullPanel.querySelector(".rr-full-hud");
    if (!hud) return;
    updateFullControls();
    hud.inert=false;
    hud.classList.add("is-visible");
    clearTimeout(fullHudTimer);
    if (state.playing) fullHudTimer=setTimeout(() => {
      hud.inert=true;
      hud.classList.remove("is-visible");
    },3500);
  }

  function back() {
    const selected=state.sheet?.kind==="select" ? state.sheet.id : "";
    if (state.sheet) state.sheet=null;
    else if (state.fullEffect) { showFull(""); return true; }
    else if (state.page==="player" || state.page==="settings") state.page=state.from;
    else if (state.playlist) state.playlist="";
    else if (state.game) {
      state.game=null;
      if (state.page==="search") loadSearch();
    } else if (state.browse) state.browse="";
    else if (state.page!=="radio") {
      state.page="radio";
    } else return false;
    render();
    if (selected) restoreSelectorFocus(selected);
    return true;
  }
  window.retroBack=back;

  const selectedPlatforms = () => state.platformMode==="selected" ? [...state.platforms] : beta ? beta.available : [];
  function saveStation() {
    try { localStorage.setItem("station", JSON.stringify({mode:state.platformMode, keys:[...state.platforms]})); }
    catch {}
  }
  function restoreStation() {
    try {
      const station=JSON.parse(localStorage.getItem("station"));
      if (station?.keys instanceof Array) state.platforms=new Set(station.keys.filter(key => platforms[key]));
      if (station?.mode==="selected" && state.platforms.size) state.platformMode="selected";
    } catch {}
  }

  function saveUi() {
    try { localStorage.setItem("ui",JSON.stringify({chart:state.chart,effect:state.effect,covers:state.covers,
      home:state.home,visual:homeEffects[state.visual].id,communitySort:state.communitySort})); }
    catch {}
  }
  function restoreUi() {
    try {
      const ui=JSON.parse(localStorage.getItem("ui"));
      if (ui?.chart==="" || platforms[ui?.chart]) state.chart=ui.chart;
      if (effects.some(effect => effect.id===ui?.effect)) state.effect=ui.effect;
      if (typeof ui?.covers==="boolean") state.covers=ui.covers;
      if (homeChoices.some(([key])=>key===ui?.home)) state.home=ui.home;
      if (communitySortChoices.some(([key])=>key===ui?.communitySort)) state.communitySort=ui.communitySort;
      const index=homeEffects.findIndex(effect=>effect.id===ui?.visual);
      if (index>=0) state.visual=index;
    } catch {}
  }

  function start(rows, id=rows[0]?.id, homeFeed="") {
    const index=rows.findIndex(track => track.id===id);
    if (index===-1) return;
    const first=homeFeed ? index : 0;
    const tracks=homeFeed ? rows.slice(first,index+25) : rows;
    send(homeFeed ? "playRadioList" : "play",{tracks,index:index-first,platforms:homeFeed ? selectedPlatforms() : [],
      personalized:false,beta:false});
  }

  function startTrackRadio(track) {
    if (!track) return;
    state.sheet=null;
    const keys=selectedPlatforms();
    const systems=keys.includes(track.platform) ? keys : [...keys, track.platform];
    notify("Собираем радио по треку…");
    send("trackRadio",{track,platforms:systems});
  }

  function startDownloads(id=state.saved.values().next().value) {
    if (!id) return;
    send("playDownloads",{id});
  }

  function startStation(keys) {
    send("radio",{platforms:keys});
  }

  const radioActive = () => state.betaRadio || (state.station && !(beta && state.indexReady));

  function startRecommendationRadio() {
    send("recommendationRadio",{platforms:selectedPlatforms(),seeds:beta ? [...beta.selected] : []});
  }

  function downloadIndex() {
    if (state.indexDownloading) return;
    send("downloadIndex");
  }

  function startRadioFlow() {
    if (beta && state.indexReady) {
      pendingRadioDownload=false;
      startRecommendationRadio();
      return;
    }
    if (beta && !indexSkipped()) {
      state.sheet={kind:"radio-prompt"};
      return;
    }
    startStation(selectedPlatforms());
  }

  function pendingRadioReady() {
    if (!pendingRadioDownload || state.indexDownloading) return;
    pendingRadioDownload=false;
    if (state.indexReady) startRecommendationRadio();
    else notify("Не удалось загрузить базу рекомендаций");
  }

  function withTrack(control, command) {
    const track=control.dataset.id ? byId.get(control.dataset.id) : current();
    if (track) send(command,{track});
    state.sheet=null;
  }

  function restoreSelectorFocus(id) {
    const region=state.page==="player" ? playerPanel : main;
    region.querySelector(`[data-select="${id}"]`)?.focus({preventScroll:true});
  }

  function addPlaylistTracks(list) {
    for (const playlist of list || []) addTracks(playlist.tracks || []);
  }
  function syncCommunityFromMine(addMissing=false) {
    const publicMine=new Map(state.mine.filter(playlist => playlist.is_public).map(playlist => [playlist.id,playlist]));
    const next=[];
    for (const item of state.community) {
      if (item.mine && !publicMine.has(item.id)) continue;
      const own=publicMine.get(item.id);
      next.push(own ? {...item,...own,mine:true,is_public:true,tracks:own.tracks,
        like_count:Math.max(0,Number(own.like_count) || 0),
        liked:Boolean(own.liked)} : item);
    }
    if (addMissing) {
      for (const own of publicMine.values()) {
        if (!next.some(item => item.id===own.id)) next.unshift({...own,mine:true,is_public:true});
      }
    }
    state.community=next;
  }
  function applyMinePayload(data, sync=true, addMissing=false) {
    if (Array.isArray(data.mine)) {
      state.mine=data.mine;
      addPlaylistTracks(state.mine);
      if (sync) syncCommunityFromMine(addMissing);
    }
    if (typeof data.author_name==="string") state.authorName=data.author_name;
    state.mineLoaded=true;
    state.mineError="";
    if (data.new_id && state.playlist===data.old_id) state.playlist=data.new_id;
    if (state.playlist && !minePlaylist(state.playlist) && !communityPlaylist(state.playlist)) state.playlist="";
  }
  function runPlaylistOp(op, payload, options={}) {
    if (playlistBusy) return false;
    playlistBusy=true;
    sendPlaylist(op,payload,data => {
      playlistBusy=false;
      if (data.error) {
        if (options.form) {
          state.sheetError=data.error;
          render();
        } else {
          notify(playlistErrorText(data.error));
          render();
        }
        return;
      }
      state.sheetError="";
      if (data.op==="like") {
        applyMinePayload(data,true,false);
        const target=state.community.find(item => item.id===data.id);
        if (target) {
          target.liked=Boolean(data.liked);
          target.like_count=Math.max(0,Number(data.like_count) || 0);
        }
      } else if (data.op==="setAuthor") {
        if (typeof data.author_name==="string") state.authorName=data.author_name;
        applyMinePayload(data,true,false);
      } else if (data.op!=="report") {
        applyMinePayload(data,true,data.op==="publish");
      }
      if (options.onOk) options.onOk(data);
      render();
    });
    return true;
  }
  function selectOption(value) {
    const {id}=state.sheet;
    state.sheet=null;
    if (id==="chart") {
      state.chart=value;
    } else if (id==="searchPlatform") {
      state.searchPlatform=value;
      state.soundtrackId="";
      loadSearch();
    } else if (id==="sleep") {
      state.sleepMinutes=Number(value);
      send("sleep",{minutes:state.sleepMinutes});
    } else if (id==="language") {
      state.language=value;
      send("language",{language:value});
    } else {
      state[id]=value;
      if (id==="home") {
        state.playlist="";
        if (value==="playlists") { loadCommunity(); loadMine(); }
      }
    }
    saveUi();
  }

  const actions = {
    "beta-next"() { beta.next(); },
    "beta-games"() { beta.chooseGames(); },
    "beta-remove"(control) { beta.toggle(Number(control.dataset.game)); },
    "beta-edit"() { beta.edit(); state.page="radio"; state.game=null; },
    "beta-finish"() {
      beta.finish();
      saveUi();
      startRadioFlow();
    },
    nav(control) {
      state.page=control.dataset.page;
      state.game=null;
      state.browse="";
      state.playlist="";
      if (state.page==="search" && state.query && !searchFeed.page && !searchFeed.loading) loadSearch();
      if (state.page==="library" && (state.library==="saved" || state.library==="games")) send("refreshFolder");
    },
    back,
    settings() { openPage("settings"); },
    "open-player"() { if (current()) openPage("player"); },
    info() { state.sheet={kind:"info"}; },
    "open-select"(control) { state.sheet={kind:"select",id:control.dataset.select}; },
    "choose-option"(control) { selectOption(control.dataset.value); },
    "open-source"() { send("openSource"); },
    "open-github"() { send("openGithub"); },
    "choose-folder"() { send("chooseFolder"); },
    "default-folder"() { send("defaultFolder"); },
    "full-visual"() {
      showFull(homeEffects[state.visual].id==="art" ? (state.effect==="none" ? "bars" : state.effect) : homeEffects[state.visual].id);
    },
    "close-visual"() { showFull(""); },
    "toggle-play"() { send("toggle"); },
    next() { send("next"); },
    prev() { send("prev"); },
    "start-radio"() {
      if (radioActive()) { send("toggle"); return; }
      startRadioFlow();
    },
    "radio-prompt-skip"() {
      try { localStorage.setItem("radioIndexSkipped","1"); } catch {}
      state.sheet=null;
      startStation(selectedPlatforms());
    },
    "radio-prompt-download"() {
      state.sheet=null;
      pendingRadioDownload=true;
      downloadIndex();
    },
    "download-index"() {
      pendingRadioDownload=false;
      downloadIndex();
    },
    "single-radio"() {
      state.platforms=new Set([state.browse]);
      state.platformMode="selected";
      saveStation();
      if (radioActive()) {
        send("radioFilter",{platforms:selectedPlatforms()});
        if (!state.wantsPlay) send("toggle");
      } else startRadioFlow();
    },
    "all-platforms"() {
      state.platformMode="all";
      saveStation();
      send("radioFilter",{platforms:selectedPlatforms()});
    },
    "platform-picker"() { state.draft=new Set(state.platforms); state.sheet={kind:"platforms"}; },
    "apply-platforms"() {
      state.platforms=new Set(state.draft);
      state.platformMode=state.platforms.size ? "selected" : "all";
      state.sheet=null;
      saveStation();
      send("radioFilter",{platforms:selectedPlatforms()});
    },
    "more-platforms"() { state.showAllPlatforms=true; },
    "browse-platform"(control) {
      state.browse=control.dataset.platform;
    },
    "open-top"(control) {
      state.chart=control.dataset.platform;
      saveUi();
      state.page="tops";
      state.browse="";
    },
    "search-type"(control) {
      state.searchType=control.dataset.kind;
      state.soundtrack="";
      state.soundtrackId="";
      state.playlist="";
      if (state.searchType==="playlists") {
        searchFeed=feed();
        loadCommunity();
      } else loadSearch();
    },
    "library-tab"(control) {
      state.library=control.dataset.kind;
      state.playlist="";
      if (state.library==="saved" || state.library==="games") send("refreshFolder");
      if (state.library==="playlists") {
        if (state.playlistTab==="favorites") loadCommunity();
        else loadMine();
      }
    },
    "playlist-lib-tab"(control) {
      state.playlistTab=control.dataset.kind==="favorites" ? "favorites" : "mine";
      state.playlist="";
      if (state.playlistTab==="favorites") loadCommunity();
      else loadMine();
    },
    "open-game"(control) {
      state.game=byId.get(control.dataset.id);
      loadSearch();
    },
    "open-soundtrack"(control) {
      const track=byId.get(control.dataset.id);
      if (!track?.platform) return;
      state.page="search";
      state.game=track;
      state.browse="";
      state.playlist="";
      state.sheet=null;
      state.query=track.game;
      state.soundtrack=track.game;
      state.soundtrackId=track.gameId;
      state.searchPlatform=track.platform;
      state.searchType="tracks";
      loadSearch();
    },
    "more-feed"(control) {
      if (control.dataset.kind==="top") loadTop(control.dataset.platform,true);
      else if (control.dataset.kind==="home") loadHome(false,true);
      else loadSearch(true);
    },
    "refresh-home"() { loadHome(true); },
    "community-sort"() { state.sheet={kind:"community-sort"}; },
    "community-sort-option"(control) {
      if (!communitySortChoices.some(([key])=>key===control.dataset.value)) return;
      state.communitySort=control.dataset.value;
      saveUi();
      state.sheet=null;
    },
    "open-playlist"(control) { state.playlist=control.dataset.id; state.sheet=null; render(); },
    "close-playlist"() { state.playlist=""; render(); },
    "play-playlist"() { const playlist=currentPlaylist(); if (playlist?.tracks?.length) start(playlist.tracks); },
    "refresh-playlists"() { loadCommunity(true); render(); },
    "refresh-mine"() { loadMine(true); render(); },
    "playlist-create"() {
      state.sheet={kind:"playlist-create"};
      state.playlistForm={};
      state.sheetError="";
    },
    "playlist-create-submit"() {
      const title=(overlay.querySelector("#rr-playlist-title")?.value || "").trim();
      const description=(overlay.querySelector("#rr-playlist-desc")?.value || "").trim();
      state.playlistForm={title,description};
      if (!title) { state.sheetError="title"; render(); return; }
      const payload={title,description};
      const trackId=state.sheet?.trackId;
      if (trackId) {
        const track=byId.get(trackId);
        if (track) payload.track=track;
      }
      runPlaylistOp("localCreate",payload,{form:true,onOk:data => {
        const added=Boolean(data.track_added);
        state.sheet=null;
        state.playlistForm={};
        notify(added ? "Трек добавлен в плейлист" : "Плейлист создан");
      }});
    },
    "playlist-menu"(control) {
      const id=control.dataset.id || state.sheet?.id;
      if (!id) return;
      state.sheet={kind:"playlist-menu",id};
      state.sheetError="";
    },
    "playlist-rename"(control) {
      const id=control.dataset.id || state.sheet?.id;
      const playlist=minePlaylist(id);
      if (!playlist) return;
      state.sheet={kind:"playlist-rename",id};
      state.playlistForm={title:playlist.title || ""};
      state.sheetError="";
    },
    "playlist-rename-submit"() {
      const id=state.sheet?.id;
      const title=(overlay.querySelector("#rr-playlist-rename")?.value || "").trim();
      state.playlistForm={title};
      if (!id) return;
      if (!title) { state.sheetError="title"; render(); return; }
      runPlaylistOp("rename",{id,title},{form:true,onOk:() => {
        state.sheet=null;
        notify("Плейлист переименован");
      }});
    },
    "playlist-describe"(control) {
      const id=control.dataset.id || state.sheet?.id;
      const playlist=minePlaylist(id);
      if (!playlist) return;
      state.sheet={kind:"playlist-describe",id};
      state.playlistForm={description:playlist.description || ""};
      state.sheetError="";
    },
    "playlist-describe-submit"() {
      const id=state.sheet?.id;
      const description=(overlay.querySelector("#rr-playlist-description")?.value || "").trim();
      if (!id) return;
      if (description.length>500) { state.sheetError="description"; render(); return; }
      runPlaylistOp("describe",{id,description},{form:true,onOk:() => {
        state.sheet=null;
        notify("Описание сохранено");
      }});
    },
    "playlist-publish"(control) {
      const id=control.dataset.id || state.sheet?.id;
      const playlist=minePlaylist(id);
      if (!playlist) return;
      if (!(playlist.tracks || []).length) { notify("В публичном плейлисте должен остаться хотя бы один трек"); return; }
      if ((playlist.tracks || []).some(track => !isVizzedTrack(track))) { notify(playlistErrorText("local_track")); return; }
      const author=(state.authorName || "").trim();
      if (!author) {
        state.sheet={kind:"playlist-publish",id};
        state.playlistForm={authorName:""};
        state.sheetError="";
        return;
      }
      runPlaylistOp("publish",{id},{onOk:() => {
        state.sheet=null;
        notify("Плейлист опубликован");
      }});
    },
    "playlist-publish-submit"() {
      const id=state.sheet?.id;
      const authorName=(overlay.querySelector("#rr-playlist-author")?.value || "").trim();
      state.playlistForm={authorName};
      if (!id) return;
      if (!authorName) { state.sheetError="author_name"; render(); return; }
      runPlaylistOp("publish",{id,author_name:authorName},{form:true,onOk:() => {
        state.sheet=null;
        state.playlistForm={};
        notify("Плейлист опубликован");
      }});
    },
    "playlist-unpublish"(control) {
      const id=control.dataset.id || state.sheet?.id;
      if (!id) return;
      state.sheet={kind:"playlist-unpublish",id};
      state.sheetError="";
    },
    "playlist-unpublish-confirm"() {
      const id=state.sheet?.id;
      if (!id) return;
      runPlaylistOp("unpublish",{id},{form:true,onOk:() => {
        state.sheet=null;
        notify("Плейлист теперь приватный");
      }});
    },
    "playlist-delete-prompt"(control) {
      const id=control.dataset.id || state.sheet?.id;
      if (!id) return;
      const returnTrack=state.sheet?.kind==="playlist-pick" ? state.sheet.trackId : "";
      state.sheet={kind:"playlist-delete",id,returnTrack};
      state.sheetError="";
    },
    "playlist-delete-confirm"() {
      const id=state.sheet?.id;
      if (!id) return;
      runPlaylistOp("delete",{id},{form:true,onOk:() => {
        const returnTrack=state.sheet?.returnTrack || "";
        state.sheet=returnTrack ? {kind:"playlist-pick",trackId:returnTrack} : null;
        notify("Плейлист удалён");
      }});
    },
    "playlist-pick-create"() {
      const trackId=state.sheet?.trackId || "";
      state.sheet={kind:"playlist-create",trackId};
      state.playlistForm={};
      state.sheetError="";
    },
    "playlist-add-open"(control) {
      const id=control.dataset.id || state.sheet?.id;
      if (!id) return;
      state.sheet={kind:"playlist-pick",trackId:id};
      state.sheetError="";
      if (!state.mineLoaded && !state.mineLoading) loadMine(true);
    },
    "playlist-add-track"(control) {
      const id=control.dataset.id;
      const trackId=state.sheet?.trackId;
      const track=byId.get(trackId);
      if (!id || !track) return;
      runPlaylistOp("trackAdd",{id,track},{onOk:() => {
        state.sheet=null;
        notify("Трек добавлен в плейлист");
      }});
    },
    "playlist-like"(control) {
      const id=control.dataset.id;
      const playlist=communityPlaylist(id) || minePlaylist(id);
      if (!playlist) return;
      runPlaylistOp("like",{id,liked:!playlist.liked},{onOk:data => {
        notify(data.liked ? "Добавлено в избранное" : "Убрано из избранного");
      }});
    },
    "playlist-report"(control) {
      const id=control.dataset.id || state.sheet?.id;
      if (!id) return;
      state.sheet={kind:"playlist-report",id};
      state.playlistForm={reason:""};
      state.sheetError="";
    },
    "playlist-report-submit"() {
      const id=state.sheet?.id;
      const reason=(overlay.querySelector("#rr-report-reason")?.value || "").trim();
      state.playlistForm={reason};
      if (!id) return;
      if (reason.length>300) return;
      runPlaylistOp("report",{id,reason},{form:true,onOk:() => {
        state.sheet=null;
        state.playlistForm={};
        notify("Жалоба отправлена");
      }});
    },
    "playlist-track-up"(control) { movePlaylistTrack(Number(control.dataset.index),-1); },
    "playlist-track-down"(control) { movePlaylistTrack(Number(control.dataset.index),1); },
    "playlist-track-remove"(control) {
      const owner=state.sheet?.playlist ? minePlaylist(state.sheet.playlist) : currentPlaylist();
      const trackId=control.dataset.id;
      if (!owner || !trackId) return;
      runPlaylistOp("trackRemove",{id:owner.id,trackId},{onOk:() => {
        state.sheet=null;
        notify("Трек убран из плейлиста");
      }});
    },
    "play-home-game"(control) {
      const games=homeTracks();
      const index=games.findIndex(track=>track.id===control.dataset.id);
      if (index>=0) send("playGames",{games:games.slice(index,index+500)});
    },
    "more-radio"() { send("moreRadio"); },
    "open-likes"() { state.page="library"; state.library="liked"; },
    "play-track"(control) {
      const id=control.dataset.id;
      if (state.page==="library" && state.library==="saved" && !state.game) {
        startDownloads(id);
        return;
      }
      const playlist=state.playlist ? currentPlaylist() : null;
      if (playlist?.tracks?.some(track => track.id===id)) {
        start(playlist.tracks,id);
        return;
      }
      const home=state.page==="radio" && !state.game;
      start(home ? homeTracks() : activeList(),id,home && homeFeeds.has(state.home) ? state.home : "");
    },
    "radio-by-track"(control) { startTrackRadio(byId.get(control.dataset.id)); },
    "play-top"() { start(chartTracks()); },
    "play-library"() {
      if (state.library==="saved") startDownloads();
      else start(activeList());
    },
    "play-game"() { start(activeList()); },
    "track-menu"(control) { state.sheet={kind:"track",id:control.dataset.id,playlist:state.playlist || ""}; state.sheetError=""; },
    "close-sheet"() { state.sheet=null; },
    like(control) { withTrack(control,"like"); },
    dislike(control) { withTrack(control,"dislike"); },
    "like-game"(control) { withTrack(control,"likeGame"); },
    "dislike-game"(control) { withTrack(control,"dislikeGame"); },
    save(control) { withTrack(control,"save"); },
    "delete-prompt"(control) {
      const id=control.dataset.id || current()?.id;
      if (id && state.saved.has(id)) state.sheet={kind:"delete",id};
    },
    "confirm-delete"(control) {
      send("delete",{id:control.dataset.id});
      state.sheet=null;
    },
    "play-next"(control) { withTrack(control,"playNext"); },
    enqueue(control) { withTrack(control,"enqueue"); },
    jump(control) { send("jump",{index:Number(control.dataset.index)}); },
    "queue-menu"(control) { state.sheet={kind:"queue",index:Number(control.dataset.index)}; },
    "queue-up"(control) { reorder(Number(control.dataset.index),-1); },
    "queue-down"(control) { reorder(Number(control.dataset.index),1); },
    "queue-remove"(control) {
      send("remove",{index:Number(control.dataset.index)});
      state.sheet=null;
    },
    shuffle() { send("shuffle",{enabled:!state.shuffle}); },
    repeat() {
      const modes=["off","one","all"];
      const mode=(modes.indexOf(state.repeat)+1)%modes.length;
      state.repeat=modes[mode];
      send("repeat",{mode});
    }
  };

  function reorder(index,offset) {
    send("move",{from:index,to:index+offset});
    state.sheet=null;
  }
  function movePlaylistTrack(index,delta) {
    const owner=state.sheet?.playlist ? minePlaylist(state.sheet.playlist) : currentPlaylist();
    if (!owner) return;
    runPlaylistOp("trackMove",{id:owner.id,index,delta},{onOk:() => {
      if (state.sheet?.kind==="track") state.sheet=null;
    }});
  }

  let pointerStart = null;
  let holdTimer;
  let swallowClickUntil = 0;
  const ambienceTouches = new Map();
  let pinchStart = 0;
  let pinchApplied = false;

  function resetPinch() {
    ambienceTouches.clear();
    pinchStart=0;
    pinchApplied=false;
  }
  function pinchDistance() {
    const [first,second]=ambienceTouches.values();
    return Math.max(1,Math.hypot(first.clientX-second.clientX,first.clientY-second.clientY));
  }
  function releasePinchPointer(event) {
    if (!ambienceTouches.delete(event.pointerId) || !pinchStart) return false;
    pinchApplied=true;
    if (!ambienceTouches.size) resetPinch();
    swallowClickUntil=performance.now()+350;
    return true;
  }
  root.addEventListener("pointerdown",event => {
    if (event.isPrimary) swallowClickUntil=0;
    if (event.target.classList.contains("rr-seek")) seeking=true;
    const target=event.target.closest("[data-gesture]");
    if (!target || event.button!==0 || state.sheet) return;
    if (target.dataset.gesture==="full" && event.pointerType==="touch" && state.fullEffect.startsWith("wmp-")) {
      ambienceTouches.set(event.pointerId,event);
      if (ambienceTouches.size>=2) {
        if (!pinchStart) pinchStart=pinchDistance();
        pointerStart=null;
        target.setPointerCapture(event.pointerId);
        return;
      }
    }
    if (!event.isPrimary) return;
    if (target.dataset.gesture==="player" && event.target.closest("button, input, select")) return;
    pointerStart={id:event.pointerId,x:event.clientX,y:event.clientY,kind:target.dataset.gesture,held:false};
    if (pointerStart.kind==="cover") holdTimer=setTimeout(() => {
      if (!pointerStart || !target.isConnected) return;
      pointerStart.held=true;
      cyclePlayerEffect();
    },520);
    target.setPointerCapture(event.pointerId);
  });
  root.addEventListener("contextmenu",event => {
    if (event.target.closest(".rr-cover")) event.preventDefault();
  });
  root.addEventListener("pointermove",event => {
    if (ambienceTouches.has(event.pointerId)) {
      ambienceTouches.set(event.pointerId,event);
      if (pinchStart && !pinchApplied && ambienceTouches.size===2) {
        const delta=pinchDistance()-pinchStart;
        if (Math.abs(delta)>=Math.max(16,pinchStart*.12)) {
          ambienceFill=delta>0;
          fullPanel.querySelector(".rr-full-stage").classList.toggle("rr-ambience-fill",ambienceFill);
          pinchApplied=true;
        }
      }
    }
    if (pointerStart?.id===event.pointerId &&
        Math.hypot(event.clientX-pointerStart.x,event.clientY-pointerStart.y)>12) clearTimeout(holdTimer);
  });
  root.addEventListener("pointercancel",event => {
    if (releasePinchPointer(event)) return;
    clearTimeout(holdTimer);
    pointerStart=null;
    seeking=false;
  });
  root.addEventListener("pointerup",event => {
    seeking=false;
    if (releasePinchPointer(event)) return;
    if (pointerStart?.id!==event.pointerId) return;
    clearTimeout(holdTimer);
    const {x,y,kind,held}=pointerStart;
    pointerStart=null;
    if (held) { swallowClickUntil=performance.now()+350; return; }
    const dx=event.clientX-x;
    const dy=event.clientY-y;
    if (Math.abs(dx)<36 && Math.abs(dy)<44) return;
    swallowClickUntil=performance.now()+280;
    const horizontal=Math.abs(dx)>Math.abs(dy);
    if (horizontal && kind==="visualizer") setVisual(state.visual+(dx<0 ? 1 : -1));
    if (horizontal && kind==="full") {
      const index=effects.findIndex(effect => effect.id===state.fullEffect);
      const count=effects.length-1;
      showFull(effects[(index+(dx<0 ? 1 : -1)+count)%count].id);
    }
    if (horizontal && kind==="cover") send(dx<0 ? "next" : "prev");
    if (!horizontal && dy>44 && state.page==="player") {
      state.page=state.from;
      render();
    }
  });

  root.addEventListener("click",event => {
    if (event.detail && performance.now()<swallowClickUntil) {
      swallowClickUntil=0;
      return;
    }
    const control=event.target.closest("button[data-action]");
    if (event.target.closest(".rr-full-stage") || control?.closest(".rr-full-hud")) {
      if (control?.dataset.action!=="close-visual") showFullHud();
    }
    if (control?.dataset.action==="visual") {
      setVisual(Number(control.dataset.index));
      return;
    }
    if (event.target.closest(".rr-visual-track")) showHomeHud();
    if (control && actions[control.dataset.action]) {
      const selected=state.sheet?.kind==="select" ? state.sheet.id : "";
      actions[control.dataset.action](control);
      if (control.dataset.action!=="back") render();
      if (control.dataset.action==="nav" && state.page==="search") {
        const query=main.querySelector("#rr-query");
        query.focus({preventScroll:true});
        query.setSelectionRange(query.value.length,query.value.length);
        send("showKeyboard");
      }
      if (state.sheet) {
        const option=state.sheet.kind==="select" && overlay.querySelector('.rr-choice-list [aria-pressed="true"]');
        (option || overlay.querySelector("button")).focus();
      } else if (selected) restoreSelectorFocus(selected);
    } else if (event.target===overlay) {
      back();
    }
  });

  root.addEventListener("scroll",event => {
    const scroller=event.target;
    if (scroller.scrollHeight-scroller.clientHeight-scroller.scrollTop>180 || state.sheet) return;
    const model=homeFeeds.get(state.home);
    if (scroller===main && state.page==="radio" && model && !state.game) {
      if (!model.loading && !model.error && model.page<model.pages) {
        loadHome(false,true);
        render();
      }
    } else if (state.page==="player" && state.radio && !state.recommendationQueue && !state.betaRadio && !state.loadingRadio && (!state.gameQueue || state.moreGames)
        && scroller.classList.contains("rr-player-body") && state.upcoming.length<48) {
      send("moreRadio");
    }
  },true);

  root.addEventListener("error",event => {
    const picture=event.target;
    if (!picture.matches?.("img[data-artwork-platform]")) return;
    const remote=picture.dataset.artworkRemote;
    if (remote) {
      delete picture.dataset.artworkRemote;
      picture.src=remote;
      return;
    }
    const platform=picture.dataset.artworkPlatform;
    delete picture.dataset.artworkPlatform;
    picture.src=(picture.classList.contains("rr-thumb") && image[platform]) || image.moon;
  },true);

  root.addEventListener("keydown",event => {
    if (event.key==="Escape" && back()) event.preventDefault();
    if (!state.sheet && !state.fullEffect && event.target.closest(".rr-visualizer")) {
      if (["ArrowLeft","ArrowRight"].includes(event.key)) {
        setVisual(state.visual+(event.key==="ArrowRight" ? 1 : -1));
        event.preventDefault();
      } else if (event.target.matches(".rr-visual-track") && ["Enter"," "].includes(event.key)) {
        showHomeHud();
        event.preventDefault();
      }
    }
    if (state.sheet?.kind==="select" && ["ArrowUp","ArrowDown","Home","End"].includes(event.key)) {
      const options=[...overlay.querySelectorAll(".rr-choice-list button")];
      const index=options.indexOf(document.activeElement);
      const target=event.key==="Home" ? 0 : event.key==="End" ? options.length-1
        : Math.max(0,Math.min(options.length-1,index+(event.key==="ArrowDown" ? 1 : -1)));
      options[target]?.focus();
      event.preventDefault();
    }
    if (event.key==="Enter" && event.target.id==="rr-query") {
      loadSearch();
      updateSearchResults();
      event.target.blur();
    }
  });

  function updateSearchResults() {
    if (state.page==="search" && !state.game) {
      const results=main.querySelector(".rr-results");
      if (results) { results.innerHTML=searchResults(); localize(results); }
    } else if (state.game && ["search","platforms","library"].includes(state.page)) render();
  }

  root.addEventListener("input",event => {
    if (event.target.matches?.("[data-playlist-field]")) {
      state.playlistForm[event.target.dataset.playlistField]=event.target.value;
    } else if (event.target.id==="rr-pick-search") {
      overlay.querySelector(".rr-pick-list").innerHTML=platformChoices(event.target.value);
      localize(overlay.querySelector(".rr-pick-list"));
    } else if (event.target.id==="rr-query") {
      state.query=event.target.value;
      state.soundtrack="";
      state.soundtrackId="";
      state.playlist="";
      clearTimeout(searchTimeout);
      if (state.searchType==="playlists" && !state.game) {
        loadCommunity();
        searchTimeout=setTimeout(() => { updateSearchResults(); },120);
      } else {
        searchFeed=feed();
        main.querySelector(".rr-results").replaceChildren();
        searchTimeout=setTimeout(() => { loadSearch(); updateSearchResults(); },400);
      }
    } else if (event.target.classList.contains("rr-seek")) {
      playerPanel.querySelector("[data-position]").textContent=time(Number(event.target.value));
    }
  });

  root.addEventListener("change",event => {
    const control=event.target;
    if (control.id==="rr-short") {
      state.short=control.checked;
      send("short",{enabled:control.checked});
      render();
    }
    if (control.id==="rr-short-seconds") {
      const seconds=control.valueAsNumber;
      if (Number.isInteger(seconds) && control.validity.valid) {
        state.shortSeconds=seconds;
        send("shortSeconds",{seconds});
      } else control.value=state.shortSeconds;
    }
    if (control.id==="rr-covers") {
      state.covers=control.checked;
      saveUi();
    }
    if (control.id==="rr-author-name") {
      const authorName=control.value.trim();
      if (authorName===state.authorName) return;
      runPlaylistOp("setAuthor",{authorName},{onOk:() => notify("Имя автора сохранено")});
    }
    if (control.id==="rr-auto-download") send("autoDownload",{enabled:control.checked});
    if (control.id==="rr-facts") send("interestingFacts",{enabled:control.checked});
    if (control.id==="rr-sleep-motion") send("sleepResetOnMotion",{enabled:control.checked});
    if (control.classList.contains("rr-seek")) send("seek",{position:Number(control.value)*1000});
    if (control.dataset.pick) {
      if (control.checked) state.draft.add(control.dataset.pick);
      else state.draft.delete(control.dataset.pick);
      overlay.querySelector('[data-action="apply-platforms"]').textContent=t(platformApplyLabel());
    }
  });

  root.addEventListener("error",event => {
    if (event.target.tagName==="IMG" && event.target.src.startsWith("https:")) event.target.src=image.moon;
  },true);

  function addTracks(rows) {
    for (const track of rows) byId.set(track.id,track);
    return rows.map(track => track.id);
  }

  function discardQueueOnly(oldIds) {
    const retained=new Set([...state.queue,...state.liked,...state.disliked,...state.saved,state.game?.id,state.sheet?.id]);
    for (const track of [...state.likedGames.values(),...state.dislikedGames.values()]) retained.add(track.id);
    for (const playlist of [...state.mine,...state.community]) for (const track of playlist.tracks || []) retained.add(track.id);
    for (const model of [searchFeed,...homeFeeds.values(),...topFeeds.values()]) {
      for (const track of model.rows) retained.add(track.id);
    }
    for (const id of oldIds) if (!retained.has(id)) byId.delete(id);
  }

  function applyCatalog(data) {
    const model=requests.get(data.token);
    requests.delete(data.token);
    if (!model || model.token!==data.token) return;
    model.loading=false;
    model.error=data.error || "";
    const isTop=model.chart!==undefined;
    const replace=isTop && model.requestPage===1;
    if (isTop && replace) model.checkedAt=Date.now();
    if (data.result) {
      addTracks(data.result.tracks);
      const previous=replace ? model.rows : [];
      if (replace) model.rows=[];
      appendFeedRows(model,data.result.tracks);
      model.page=data.page;
      model.pages=Math.max(data.page,data.result.pages);
      if (previous.length) discardQueueOnly(previous.map(track=>track.id));
    }
    if (isTop && model.page) saveTop(model);
    if (model===searchFeed) updateSearchResults();
    else if (["radio","platforms","tops"].includes(state.page)) render();
  }

  function appendFeedRows(model, rows) {
    const unique=new Map(model.rows.map(track=>[track.id,track]));
    for (const track of rows) unique.set(track.id,track);
    model.rows=[...unique.values()];
  }

  function applyState(data) {
    const firstState=!playerReady;
    playerReady=true;
    const oldId=current()?.id;
    const wasPlaying=state.playing;
    const oldQueue=state.queue;
    state.queue=addTracks(data.queue);
    state.upcoming=data.upcoming || [];
    state.factEntry=data.factEntry;
    state.preloadStatus=data.preloadStatus;
    state.history=data.history || [];
    state.index=data.index;
    state.playing=data.playing;
    state.wantsPlay=data.wantsPlay;
    state.buffering=data.buffering;
    state.repeat=["off","one","all"][data.repeat] || "off";
    state.shuffle=data.shuffle;
    state.deadline=data.deadline;
    state.sleepMinutes=data.sleepMinutes || 0;
    state.sleepResetOnMotion=Boolean(data.sleepResetOnMotion);
    state.radio=data.radio;
    state.gameQueue=Boolean(data.gameQueue);
    state.moreGames=Boolean(data.moreGames);
    state.loadingGame=data.loadingGame || "";
    state.station=data.station;
    state.startingStation=data.startingStation;
    state.recommendationQueue=Boolean(data.recommendationFeedId);
    state.betaRadio=Boolean(data.betaRadio);
    state.betaRevision=data.betaRevision || 0;
    state.indexReady=Boolean(data.indexReady);
    state.indexDownloading=Boolean(data.indexDownloading);
    state.indexProgress=Math.max(0,Math.min(100,Number(data.indexProgress)||0));
    state.language=data.language || state.language;
    state.version=data.version || state.version;
    if (typeof data.authorName==="string") state.authorName=data.authorName;
    state.downloadFolder=data.downloadFolder || state.downloadFolder;
    state.customFolder=data.customFolder;
    state.folderAccess=Boolean(data.folderAccess);
    state.loadingRadio=data.loadingRadio;
    state.short=data.short;
    state.shortSeconds=data.shortSeconds || 20;
    state.autoDownload=data.autoDownload;
    state.factsEnabled=Boolean(data.factsEnabled);
    state.liked=new Set(addTracks(data.liked));
    state.disliked=new Set(addTracks(data.disliked));
    state.saved=new Set(addTracks(data.saved));
    state.likedGames=new Map((data.likedGames || []).map(track=>[gameKey(track),track]));
    state.dislikedGames=new Map((data.dislikedGames || []).map(track=>[gameKey(track),track]));
    for (const track of [...state.likedGames.values(),...state.dislikedGames.values()]) {
      if (!byId.has(track.id)) byId.set(track.id,track);
    }
    discardQueueOnly(oldQueue);
    state.pendingDownloads=new Set(data.pendingDownloads);
    if (firstState) {
      loadMine(true);
      if (state.home==="playlists") loadCommunity();
    }
    if (current()?.id!==oldId) { state.position=0; state.duration=0; }
    updateFullControls();
    if (state.fullEffect && wasPlaying!==state.playing &&
        (!state.wantsPlay || fullPanel.querySelector(".rr-full-hud.is-visible"))) showFullHud();
    if (pendingRadioDownload && state.indexReady && !state.indexDownloading) {
      pendingRadioDownload=false;
      startRecommendationRadio();
    }
    render();
  }

  function applyIndex(data) {
    const wasDownloading=state.indexDownloading;
    state.indexReady=Boolean(data.ready);
    state.indexDownloading=Boolean(data.downloading);
    state.indexProgress=Math.max(0,Math.min(100,Number(data.progress)||0));
    state.indexError=data.error || "";
    updateIndexDom();
    if (wasDownloading!==state.indexDownloading) render();
    if (!state.indexDownloading) {
      if (pendingRadioDownload) pendingRadioReady();
      else if (wasDownloading) notify(state.indexError || !state.indexReady
        ? "Не удалось загрузить базу рекомендаций" : "База рекомендаций загружена");
    }
  }

  function applyProgress(data) {
    state.position=Math.floor(data.position/1000);
    state.duration=Math.floor(data.duration/1000);
    const seek=playerPanel.querySelector(".rr-seek");
    if (state.page==="player" && seek && !seeking) {
      const duration=state.duration || current()?.seconds || 0;
      seek.max=duration;
      seek.value=state.position;
      playerPanel.querySelector("[data-position]").textContent=time(state.position);
      playerPanel.querySelector("[data-duration]").textContent=time(duration);
    }
    root.querySelectorAll("[data-timer]").forEach(label => { label.textContent=formatTimer(); });
    root.querySelectorAll("[data-timer-minutes]").forEach(label => { label.textContent=timerMinutes(); });
    RetroVisuals.frame(visibleCanvas(),data.pcm);
  }

  function applyCommunityData(data) {
    if (data.token!==communityToken) return;
    clearTimeout(communityTimer);
    communityRetries=0;
    state.communityLoading=false;
    if (Array.isArray(data.community)) {
      state.community=data.community;
      addPlaylistTracks(state.community);
    }
    if (Array.isArray(data.mine) || typeof data.author_name==="string") applyMinePayload(data,false);
    state.communityError=data.error || "";
    state.communityLoaded=true;
    if (state.playlist && state.page==="radio" && state.home==="playlists" && !selectedPlaylist()) state.playlist="";
    render();
  }
  function applyMineData(data) {
    if (data.token!==mineToken) return;
    clearTimeout(mineTimer);
    state.mineLoading=false;
    state.mineError=data.error || "";
    if (!data.error) applyMinePayload(data,false);
    state.mineLoaded=true;
    if (state.page==="library" || state.sheet?.kind==="playlist-pick") render();
  }
  function applyPlaylists(data) {
    if (data.op==="community") { applyCommunityData(data); return; }
    if (data.op==="mine") { applyMineData(data); return; }
    const callback=playlistCallbacks.get(data.token);
    playlistCallbacks.delete(data.token);
    playlistBusy=false;
    if (callback) {
      callback(data);
      return;
    }
    if (data.error) {
      notify(playlistErrorText(data.error));
      render();
    }
  }

  window.retroEvent=(name,data) => {
    if (name==="catalog") applyCatalog(data);
    if (name==="state") applyState(data);
    if (name==="index") applyIndex(data);
    if (name==="progress") applyProgress(data);
    if (name==="playlists") applyPlaylists(data);
    if (name==="playlistsUpdated") {
      state.communityLoaded=false;
      state.mineLoaded=false;
      loadMine(true);
      if (state.home==="playlists") loadCommunity(true);
    }
    if (name==="message") notify(data);
    if (name==="fullInsets") {
      ["top","right","bottom","left"].forEach((edge,index) =>
        fullPanel.style.setProperty("--rr-safe-"+edge,`${data[index]/window.devicePixelRatio}px`));
    }
  };

  restoreStation();
  root.addEventListener("change",event=>{
    if (beta && event.target.matches("input[data-beta-platform]")) {
      beta.togglePlatform(event.target.dataset.betaPlatform);
      render();
    }
    if (beta && event.target.matches("input[data-beta-game]")) {
      beta.toggle(Number(event.target.dataset.betaGame));
      render();
    }
  });
  restoreUi();
  if (beta) {
    if (state.chart && !platforms[state.chart]) state.chart=beta.activePlatforms()[0] || "";
    state.searchPlatform=beta.activePlatforms()[0] || "";
  }
  render();
  send("sync");
})();
