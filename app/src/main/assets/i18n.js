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
    "Например, Chrono Trigger":"Try Chrono Trigger","Платформа":"Platform","Треки":"Tracks","Игры":"Games","Случайные игры":"Random games",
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
    "Радио теперь подбирает музыку под слушателя":"Radio now picks music for you",
    "Плейлисты сообщества":"Community playlists","Плейлисты":"Playlists","Плейлист":"Playlist",
    "Добавить плейлист":"Add playlist","Добавить в плейлист":"Add to playlist","Создать новый плейлист":"Create new playlist",
    "Новый плейлист":"New playlist","Название":"Title","Описание":"Description",
    "Описание (необязательно)":"Description (optional)","Описание плейлиста":"Playlist description",
    "Переименовать плейлист":"Rename playlist","Публикация плейлиста":"Publish playlist",
    "Сделать плейлист приватным?":"Make playlist private?","Удалить плейлист?":"Delete playlist?",
    "Жалоба на плейлист":"Report playlist","Переименовать":"Rename","Изменить описание":"Edit description",
    "Сделать публичным":"Make public","Сделать приватным":"Make private","Удалить плейлист":"Delete playlist",
    "Управление":"Manage","Меню плейлиста":"Playlist menu","Пожаловаться":"Report",
    "Отмена":"Cancel","Создать":"Create","Сохранить":"Save","Опубликовать":"Publish",
    "Например, Любимая музыка":"For example, Favorite music","Пара слов о плейлисте":"A few words about the playlist",
    "Ваше имя":"Your name","Имя автора":"Author name","Показывается в публичных плейлистах":"Shown on public playlists",
    "Трек будет добавлен в новый плейлист.":"The track will be added to the new playlist.",
    "Плейлист будет храниться на этом устройстве, пока вы не сделаете его публичным.":"The playlist stays on this device until you publish it.",
    "Плейлист появится в разделе «Плейлисты сообщества». В публичный плейлист можно добавлять только треки Vizzed.":"The playlist will appear in Community playlists. Only Vizzed tracks can be added to a public playlist.",
    "Плейлист будет удалён из сообщества. Лайки и публикация будут сброшены.":"The playlist will be removed from the community. Likes and publication will be reset.",
    "Плейлист будет удалён с устройства.":"The playlist will be deleted from this device.",
    "Он также будет удалён из сообщества.":"It will also be removed from the community.",
    "Жалоба будет отправлена модератору.":"The report will be sent to the moderator.",
    "Причина жалобы (необязательно)":"Report reason (optional)","Что не так с этим плейлистом?":"What is wrong with this playlist?",
    "Отправить жалобу":"Send report","В плейлисте":"In playlist",
    "Загрузка плейлистов…":"Loading playlists…","Плейлисты сообщества пока не загружены":"Community playlists are not loaded yet",
    "Здесь появятся ваши плейлисты":"Your playlists will appear here","В плейлисте пока нет треков":"No tracks in this playlist yet",
    "Плейлистов пока нет":"No playlists yet","Уже в плейлисте":"Already in playlist","Только треки Vizzed":"Vizzed tracks only",
    "← Плейлисты":"← Playlists","← Сообщество":"← Community","Личный плейлист":"Private playlist",
    "Публичный":"Public","Личный":"Private","Поднять выше":"Move up","Опустить ниже":"Move down",
    "Убрать из плейлиста":"Remove from playlist","В избранное":"Add to favorites","В избранном":"In favorites",
    "Добавить в избранное":"Add to favorites","Убрать из избранного":"Remove from favorites",
    "Трек добавлен в плейлист":"Track added to playlist","Плейлист создан":"Playlist created",
    "Плейлист переименован":"Playlist renamed","Описание сохранено":"Description saved",
    "Плейлист опубликован":"Playlist published","Плейлист теперь приватный":"Playlist is now private",
    "Плейлист удалён":"Playlist deleted","Трек убран из плейлиста":"Track removed from playlist",
    "Добавлено в избранное":"Added to favorites","Убрано из избранного":"Removed from favorites",
    "Жалоба отправлена":"Report sent","Имя автора сохранено":"Author name saved",
    "Введите название плейлиста":"Enter a playlist title","Слишком длинное описание":"Description is too long",
    "Укажите имя автора":"Enter the author name",
    "В публичный плейлист можно добавлять только треки Vizzed":"Only Vizzed tracks can be added to a public playlist",
    "В публичном плейлисте должен остаться хотя бы один трек":"A public playlist must keep at least one track",
    "Не удалось сохранить треки":"Could not save tracks","Этот трек уже есть в плейлисте":"This track is already in the playlist",
    "Слишком много треков в плейлисте":"Too many tracks in the playlist",
    "Слишком много плейлистов на устройстве":"Too many playlists on this device",
    "Сервер перегружен, попробуйте позже":"Server is busy, try again later",
    "Нет доступа к изменению плейлиста":"You cannot edit this playlist","Плейлист не найден":"Playlist not found",
    "Ошибка устройства":"Device error","Нет соединения с сервером плейлистов":"Cannot reach the playlist server",
    "Ошибка сервера плейлистов":"Playlist server error","Слишком длинная причина жалобы":"Report reason is too long",
    "Плейлист слишком большой":"Playlist is too large","Ошибка запроса":"Request error",
    "Ошибка избранного":"Favorites error","Ошибка обложки":"Cover error","Ошибка плейлиста":"Playlist error",
    "Изменить любимые игры":"Edit favorite games",
    "Сначала новые":"Newest first","Сначала старые":"Oldest first","По алфавиту":"Alphabetical","По лайкам":"Most liked",
    "Сортировка плейлистов":"Sort playlists","Название, автор или трек":"Title, author or track",
    "Поиск плейлистов по названию, автору и трекам":"Search playlists by title, author and tracks",
    "Плейлисты не найдены":"No playlists found","Мои плейлисты":"My playlists","Избранные плейлисты":"Favorite playlists",
    "Здесь появятся избранные плейлисты":"Favorite playlists will appear here","← Поиск":"← Search",
    "Уникальное имя для публичных плейлистов":"Unique name for public playlists",
    "Это имя уже занято другим автором":"This author name is already taken",
    "Устройство заблокировано модератором":"Your device is blocked by a moderator"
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
      [/^Сортировка: (.*)$/, (_, label) => "Sort: "+(english[label] || label)],
      [/^Топ треков: (.*)$/, (_, platform) => "Top tracks · "+(platform==="все платформы" ? "all platforms" : platform)],
      [/^Доступно офлайн · /, "Available offline · "],
      [/^Все платформы · /, "All platforms · "],
      [/^Осталось /, "Remaining "],
      [/^(\d+) мин$/, "$1 min"],
      [/^Загрузка… (\d+)%$/, (_, percent) => "Downloading… "+percent+"%"],
      [/^· выбрано (\d+)$/, "· $1 selected"],
      [/^Применить · /, "Apply · "],
      [/^Повтор · (.*)$/, (_, mode) => "Repeat · "+(english[mode] || mode)],
      [/^Автор: (.*)$/, "Author: $1"],
      [/^Треков: (\d+) · Лайков: (\d+)$/, "Tracks: $1 · Likes: $2"],
      [/^(Публичный|Личный) · Треков: (\d+) · Лайков: (\d+)$/, (_, status, tracks, likes) => (status==="Публичный" ? "Public" : "Private")+" · Tracks: "+tracks+" · Likes: "+likes],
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
