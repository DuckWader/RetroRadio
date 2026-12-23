const RetroI18n = (() => {
  const english = {
    "Предзагрузка…":"Preloading…","Готов к воспроизведению":"Ready to play","Предзагрузка не удалась":"Preload failed",
    "Интересный факт":"Game fact","Ищем факт…":"Looking up a fact…",
    "Нет нового факта для этой игры":"No new fact for this game","Источник фактов недоступен":"Fact source unavailable",
    "Голос для выбранного языка недоступен":"Voice unavailable for the selected language",
    "Радио":"Radio","Поиск":"Search","Платформы":"Platforms","Топы":"Charts","Медиатека":"Library",
    "Настройки":"Settings","Плеер":"Player","Сейчас играет":"Now playing","Очередь":"Queue","Далее":"Up next",
    "Выключен":"Off","Трек":"One track","Пауза":"Pause","Воспроизвести":"Play","Недавно играли":"Recently played",
    "Убрать дизлайк":"Remove dislike","Убрать лайк":"Remove like","Поставить лайк":"Like","Поставить дизлайк":"Dislike",
    "Действия с треком":"Track actions","Треки не найдены":"No tracks found","Загрузка…":"Loading…",
    "Радио по треку":"Track radio","Собираем радио по треку…":"Building track radio…",
    "Радио по треку включено":"Track radio started",
    "GitHub проекта":"Project GitHub","Не удалось собрать радио по треку":"Could not build track radio",
    "Повторить":"Retry","Показать ещё":"Show more","Пиксель-арт":"Pixel art","Спектр Winamp":"Winamp spectrum",
    "Огненный спектр":"Fire spectrum","Узкие полосы":"Thin bars","Осциллограф · линия":"Oscilloscope · line",
    "Осциллограф · точки":"Oscilloscope · dots","Осциллограф · заливка":"Oscilloscope · solid",
    "Звуковой цветок":"Audio flower","Жидкий контур":"Liquid outline","Лучевой спектр":"Spectrum rays",
    "Звуковые кольца":"Audio rings","Радиальный эквалайзер":"Radial equalizer","Зеркальные блоки":"Mirrored blocks",
    "Без эффектов":"No effects","На весь экран":"Full screen","Выйти из полноэкранного режима":"Exit full screen",
    "Визуализация радио":"Radio visualization","Выбор визуализации":"Choose a visualization",
    "Игры не найдены":"No games found","Радио по играм":"Video game radio","Саундтреки с Vizzed":"Soundtracks from Vizzed",
    "Все платформы":"All platforms","Выбранные платформы":"Selected platforms","Подбираем треки…":"Finding tracks…",
    "Подборка на главной":"Home feed","Случайные треки":"Random tracks","Любимые треки":"Liked tracks","Рекомендации":"Recommendations",
    "Обновить":"Refresh","Медиатека →":"Library →",
    "Слушать радио":"Play radio","Все топы →":"All charts →","Поиск игр, треков и композиторов":"Find games, tracks and composers",
    "Например, Chrono Trigger":"Try Chrono Trigger","Платформа":"Platform","Треки":"Tracks","Игры":"Games",
    "Композиторы":"Composers","Например, Koji Kondo":"Try Koji Kondo",
    "Радио платформы":"Platform radio","Топ треков":"Top tracks","Лучшие на Vizzed":"Popular on Vizzed",
    "Слушать топ":"Play chart","Лайки":"Likes","Загрузки":"Downloads","Слушать всё":"Play all",
    "Здесь появятся скачанные треки":"Downloaded tracks appear here","Здесь появятся понравившиеся треки":"Liked tracks appear here",
    "Воспроизведение":"Playback","Отсеивать короткие треки":"Skip short tracks","Радио и подборки на главной":"Radio and home picks",
    "Сбрасывать таймер при движении":"Reset timer on motion","Интересные факты":"Interesting facts",
    "Минимальная длина, сек.":"Minimum length, seconds","Таймер сна":"Sleep timer","Интерфейс":"Interface",
    "Визуализация в плеере":"Player visualization","Включить обложки альбомов":"Show album covers","Язык":"Language",
    "Хранилище":"Storage","Автозагрузка понравившихся песен":"Auto-download liked tracks",
    "Сохранять текущий трек с лайком во время воспроизведения":"Save the current track when it is liked and playing",
    "Папка загрузок":"Download folder","Вернуть стандартную папку":"Restore default folder","Очередь пуста":"Queue is empty",
    "Открыть доступ ко всей папке":"Allow access to the whole folder",
    "Буферизация…":"Buffering…","Позиция воспроизведения":"Playback position","Перемешивание":"Shuffle",
    "Предыдущий трек":"Previous track","Следующий трек":"Next track","В лайках":"Liked","Лайк":"Like","Дизлайк":"Dislike",
    "Удалить":"Delete","Скачать":"Download","Порядок в очереди":"Queue order","Очередь закончилась":"End of queue",
    "Слушать саундтрек":"Play soundtrack","Свернуть плеер":"Minimize player","Назад":"Back","Разделы":"Sections",
    "Платформы для радио":"Radio platforms","Найти платформу":"Find a platform","О приложении":"About",
    "Автор":"Author","Помощник в разработке":"Development assistant","Источник музыки":"Music source",
    "Визуализация":"Visualizations","Удалить скачанный трек?":"Delete downloaded track?","Нет":"No","Да":"Yes",
    "Поднять":"Move up","Опустить":"Move down","Убрать из очереди":"Remove from queue",
    "Играть следующим":"Play next","Добавить в очередь":"Add to queue","Удалить из загрузок":"Delete from downloads",
    "Открыть весь саундтрек данной игры":"Open the full game soundtrack","Закрыть":"Close",
    "Платформы не найдены":"No platforms found","Применить · все платформы":"Apply · all platforms",
    "Убрать лайк игры":"Remove game like","Поставить лайк игре":"Like game","Убрать дизлайк игры":"Remove game dislike",
    "Лайк игре":"Like game","Дизлайк игре":"Dislike game",
    "Исключить игру из радио":"Exclude game from radio","Игра добавлена в лайки":"Game liked",
    "Игра убрана из лайков":"Game unliked","Игра исключена из радио":"Game excluded from radio",
    "Дизлайк игры снят":"Game dislike removed","Добавлено в лайки":"Added to likes","Убрано из лайков":"Removed from likes",
    "Убрано из рекомендаций радио":"Removed from radio recommendations","Дизлайк снят":"Dislike removed",
    "Таймер сна остановил воспроизведение":"Playback stopped by sleep timer",
    "Каталог Vizzed недоступен. Попробуй снова.":"Vizzed catalog unavailable. Try again.",
    "Vizzed недоступен. Проверь интернет и попробуй ещё раз.":"Vizzed unavailable. Check your connection and try again.",
    "Для выбранных платформ треки не найдены":"No tracks found for selected platforms",
    "Не удалось добавить треки":"Could not add tracks","Трек уже скачан":"Track already downloaded",
    "Трек автоматически сохранён":"Track saved automatically","Трек сохранён в Загрузках":"Track saved to Downloads",
    "Не удалось обновить список загрузок":"Could not refresh downloads","Не удалось скачать трек":"Could not download track",
    "Трек удалён из Загрузок":"Track deleted from Downloads","Не удалось удалить файл":"Could not delete file",
    "Папка загрузок выбрана":"Download folder selected","Нет доступа к выбранной папке":"Cannot access selected folder",
    "Плеер запускается. Попробуй ещё раз.":"Player is starting. Try again.",
    "Не удалось выполнить действие":"Could not complete action","Не удалось прочитать состояние плеера":"Could not read player state",
    "Vizzed не ответил вовремя.":"Vizzed took too long to respond.",
    "Нет соединения с аудиосервером Vizzed.":"Cannot reach the Vizzed audio server.",
    "Vizzed не отдал аудиофайл.":"Vizzed did not return the audio file.",
    "Подборки автора":"Author playlists",
    "База рекомендаций":"Recommendation index",
    "Для лучшей подборки музыки загрузите базу рекомендаций ~50 МБ. В дальнейшем это можно сделать в настройках.":"For better music picks, download the recommendation index (~50 MB). You can also do this later in Settings.",
    "Пропустить":"Skip","Загрузить":"Download","Загрузить базу рекомендаций":"Download recommendation index",
    "Загрузка базы рекомендаций…":"Downloading recommendation index…",
    "Загрузка базы рекомендаций":"Downloading recommendation index",
    "Не загружена · ~50 МБ":"Not loaded · ~50 MB","Загружена":"Downloaded",
    "База рекомендаций загружена":"Recommendation index downloaded",
    "Не удалось загрузить базу рекомендаций":"Could not download the recommendation index",
    "Не удалось прочитать базу рекомендаций.":"Could not read the recommendation index.",
    "Радио теперь подбирает музыку под слушателя":"Radio now picks music for you"
  };

  function defaultLanguage() {
    const locale=navigator.language.toLowerCase();
    const russian=["ru","be","uk","kk","ky","uz","tg","tk","hy","az","ka","mo"];
    return russian.includes(locale.split("-")[0]) || locale.endsWith("-md") ? "ru" : "en";
  }
  function translate(value, language) {
    if (language!=="en") return value;
    if (Object.prototype.hasOwnProperty.call(english,value)) return english[value];
    const transforms = [
      [/^Топ треков: (.*)$/, (_, platform) => "Top tracks · "+(platform==="все платформы" ? "all platforms" : platform)],
      [/^Доступно офлайн · /, "Available offline · "],
      [/^Все платформы · /, "All platforms · "],
      [/^Осталось /, "Remaining "],
      [/^(\d+) мин$/, "$1 min"],
      [/^Загрузка… (\d+)%$/, (_, percent) => "Downloading… "+percent+"%"],
      [/^· выбрано (\d+)$/, "· $1 selected"],
      [/^Применить · /, "Apply · "],
      [/^Повтор · (.*)$/, (_, mode) => "Repeat · "+(english[mode] || mode)],
      [/^Вы уверены, что хотите удалить «(.*)» из загрузок\?$/, "Delete “$1” from downloads?"],
      [/^Не удалось воспроизвести трек\. (.*)$/, (_, detail) => "Could not play track. "+(english[detail] || detail.replace("Ошибка плеера","Player error"))]
    ];
    for (const [pattern, replacement] of transforms) if (pattern.test(value)) return value.replace(pattern,replacement);
    return value;
  }
  function localize(region, language) {
    if (language!=="en") return;
    const walker=document.createTreeWalker(region,NodeFilter.SHOW_TEXT);
    for (let node=walker.nextNode();node;node=walker.nextNode()) {
      if (node.parentElement.closest("[data-original]")) continue;
      const label=node.data.trim();
      const translated=translate(label,language);
      if (translated!==label) node.data=node.data.replace(label,()=>translated);
    }
    for (const node of region.querySelectorAll("[aria-label], [data-tooltip], [placeholder]")) {
      for (const name of ["aria-label","data-tooltip","placeholder"]) {
        if (node.hasAttribute(name)) node.setAttribute(name,translate(node.getAttribute(name),language));
      }
    }
  }
  return {defaultLanguage,translate,localize};
})();
