<?php
declare(strict_types=1);

define('RR_API', true);
require __DIR__ . '/config.php';
require __DIR__ . '/common.php';

if (session_status() !== PHP_SESSION_ACTIVE) {
    $https = (!empty($_SERVER['HTTPS']) && $_SERVER['HTTPS'] !== 'off')
        || (($_SERVER['HTTP_X_FORWARDED_PROTO'] ?? '') === 'https');
    session_set_cookie_params([
        'httponly' => true,
        'samesite' => 'Lax',
        'secure' => $https,
        'path' => '/',
    ]);
    session_start();
}

if (rr_debug()) {
    ini_set('display_errors', '1');
    error_reporting(E_ALL);
} else {
    ini_set('display_errors', '0');
}

function h($value): string
{
    return htmlspecialchars((string) $value, ENT_QUOTES | ENT_SUBSTITUTE, 'UTF-8');
}

function admin_confirm(string $message): string
{
    $json = json_encode($message, JSON_UNESCAPED_UNICODE | JSON_HEX_TAG | JSON_HEX_APOS | JSON_HEX_AMP | JSON_HEX_QUOT);
    if ($json === false) $json = '""';
    return 'onsubmit="return confirm(' . h($json) . ');"';
}

function admin_clip(string $value, int $max): string
{
    if (function_exists('mb_substr')) return mb_substr($value, 0, $max, 'UTF-8');
    return substr($value, 0, $max);
}

function admin_url(string $query = ''): string
{
    return 'admin.php' . ($query === '' ? '' : '?' . $query);
}

function admin_redirect(string $query = ''): void
{
    header('Location: ' . admin_url($query));
    exit;
}

function admin_device_id($value): string
{
    if (!is_string($value) || !preg_match('/^[A-Za-z0-9._-]{8,64}$/', $value)) {
        throw new InvalidArgumentException('Неверный id устройства');
    }
    return $value;
}

$error = '';
$flash = isset($_GET['done']) && is_string($_GET['done']) ? $_GET['done'] : '';

if (($_SERVER['REQUEST_METHOD'] ?? 'GET') === 'POST') {
    $action = isset($_POST['action']) && is_string($_POST['action']) ? $_POST['action'] : '';
    if ($action === 'login') {
        $password = isset($_POST['password']) && is_string($_POST['password']) ? $_POST['password'] : '';
        if (hash_equals(ADMIN_PASSWORD, $password)) {
            session_regenerate_id(true);
            $_SESSION['rr_admin'] = true;
            $_SESSION['rr_csrf'] = bin2hex(random_bytes(16));
            admin_redirect();
        }
        usleep(600000);
        $error = 'Неверный пароль';
    } elseif (empty($_SESSION['rr_admin'])) {
        $error = 'Нужно войти';
    } else {
        $csrf = isset($_POST['csrf']) && is_string($_POST['csrf']) ? $_POST['csrf'] : '';
        if (empty($_SESSION['rr_csrf']) || !hash_equals((string) $_SESSION['rr_csrf'], $csrf)) {
            $error = 'Сессия устарела, обнови страницу';
        } else {
            try {
                $pdo = rr_db();
                if ($action === 'logout') {
                    $_SESSION = [];
                    session_destroy();
                    admin_redirect();
                }
                if ($action === 'ban' || $action === 'unban') {
                    $deviceId = admin_device_id($_POST['device_id'] ?? '');
                    if ($action === 'ban') {
                        $reason = isset($_POST['reason']) && is_string($_POST['reason'])
                            ? trim($_POST['reason']) : '';
                        if (rr_strlen($reason) > 300) $reason = admin_clip($reason, 300);
                        $stmt = $pdo->prepare(
                            'INSERT INTO banned_devices (device_id, reason, created_at)
                             VALUES (?, ?, ?)
                             ON DUPLICATE KEY UPDATE reason = VALUES(reason), created_at = VALUES(created_at)'
                        );
                        $stmt->execute([$deviceId, $reason, rr_now()]);
                        admin_redirect('done=ban');
                    }
                    $pdo->prepare('DELETE FROM banned_devices WHERE device_id = ?')->execute([$deviceId]);
                    admin_redirect('done=unban');
                }
                if ($action === 'release_nick') {
                    $key = isset($_POST['nickname_key']) && is_string($_POST['nickname_key'])
                        ? rr_normalize_nickname($_POST['nickname_key']) : '';
                    if ($key === '' || rr_strlen($key) > 160) {
                        $error = 'Неверный ник';
                    } else {
                        $pdo->prepare('DELETE FROM nicknames WHERE nickname_key = ?')->execute([$key]);
                        admin_redirect('done=release_nick');
                    }
                } elseif ($action === 'hide' || $action === 'unhide') {
                    $id = isset($_POST['id']) && is_string($_POST['id']) ? $_POST['id'] : '';
                    if (!preg_match('/^[A-Za-z0-9_-]{1,24}$/', $id)) {
                        $error = 'Неверный id';
                    } else {
                        $stmt = $pdo->prepare('UPDATE playlists SET is_hidden = ? WHERE id = ?');
                        $stmt->execute([$action === 'hide' ? 1 : 0, $id]);
                        admin_redirect('done=' . $action);
                    }
                } elseif ($action === 'delete') {
                    $id = isset($_POST['id']) && is_string($_POST['id']) ? $_POST['id'] : '';
                    if (!preg_match('/^[A-Za-z0-9_-]{1,24}$/', $id)) {
                        $error = 'Неверный id';
                    } else {
                        $deviceStmt = $pdo->prepare('SELECT device_id FROM playlists WHERE id = ?');
                        $deviceStmt->execute([$id]);
                        $ownerDevice = $deviceStmt->fetchColumn();
                        $pdo->beginTransaction();
                        try {
                            $pdo->prepare('DELETE FROM playlist_likes WHERE playlist_id = ?')->execute([$id]);
                            $pdo->prepare('DELETE FROM playlist_reports WHERE playlist_id = ?')->execute([$id]);
                            $pdo->prepare('DELETE FROM playlists WHERE id = ?')->execute([$id]);
                            if ($ownerDevice !== false) {
                                rr_release_unused_nicknames($pdo, (string) $ownerDevice);
                            }
                            $pdo->commit();
                        } catch (Throwable $e) {
                            if ($pdo->inTransaction()) $pdo->rollBack();
                            throw $e;
                        }
                        admin_redirect('done=delete');
                    }
                } else {
                    $error = 'Неизвестное действие';
                }
            } catch (Throwable $e) {
                $error = rr_debug() ? $e->getMessage() : ($e instanceof InvalidArgumentException
                    ? $e->getMessage() : 'Ошибка базы данных');
            }
        }
    }
}

$logged = !empty($_SESSION['rr_admin']);
if (!$logged) {
    ?><!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>RetroRadio · Модерация</title>
<style>
:root{color-scheme:dark}*{box-sizing:border-box}
body{margin:0;min-height:100vh;display:grid;place-items:center;background:#191626;color:#f3efff;font:16px/1.45 system-ui,-apple-system,"Segoe UI",sans-serif;padding:20px}
form{width:min(100%,360px);background:#242036;border:1px solid #3a3357;border-radius:16px;padding:22px;display:grid;gap:12px}
h1{font-size:20px;margin:0}
p{margin:0;color:#b8afd6;font-size:14px}
input{width:100%;padding:11px 12px;border-radius:10px;border:1px solid #4a416e;background:#171426;color:#fff;font:inherit}
button{padding:11px 14px;border-radius:10px;border:0;background:#7c5cff;color:#fff;font:inherit;font-weight:600;cursor:pointer}
.err{color:#ff9aa8;font-size:14px}
</style></head><body>
<form method="post" action="admin.php">
  <h1>RetroRadio · Модерация</h1>
  <p>Плейлисты сообщества, ники авторов и блокировки устройств.</p>
  <?php if ($error !== ''): ?><div class="err"><?= h($error) ?></div><?php endif; ?>
  <input type="password" name="password" placeholder="Пароль администратора" autocomplete="current-password" autofocus required>
  <input type="hidden" name="action" value="login">
  <button type="submit">Войти</button>
</form>
</body></html><?php
    exit;
}

$csrf = (string) ($_SESSION['rr_csrf'] ?? '');
$playlists = [];
$reportsByPlaylist = [];
$bannedDevices = [];
$bannedSet = [];
$nicknames = [];
$dbError = '';
try {
    $pdo = rr_db();
    $stmt = $pdo->query(
        "SELECT p.*,
                (SELECT COUNT(*) FROM playlist_likes l WHERE l.playlist_id = p.id) AS like_count,
                (SELECT COUNT(*) FROM playlist_reports r WHERE r.playlist_id = p.id) AS report_count
         FROM playlists p
         ORDER BY p.is_hidden DESC, report_count DESC, p.updated_at DESC"
    );
    $playlists = $stmt->fetchAll();
    $reports = $pdo->query(
        'SELECT playlist_id, reason, created_at FROM playlist_reports ORDER BY created_at DESC'
    )->fetchAll();
    foreach ($reports as $report) {
        $reportsByPlaylist[$report['playlist_id']][] = $report;
    }
    $bannedDevices = $pdo->query(
        'SELECT * FROM banned_devices ORDER BY created_at DESC'
    )->fetchAll();
    foreach ($bannedDevices as $banned) {
        $bannedSet[(string) $banned['device_id']] = true;
    }
    $nicknames = $pdo->query(
        "SELECT n.*,
                (SELECT COUNT(*) FROM playlists p
                 WHERE p.device_id = n.device_id AND p.is_public = 1) AS playlist_count
         FROM nicknames n
         ORDER BY n.nickname_key ASC"
    )->fetchAll();
} catch (Throwable $e) {
    $dbError = rr_debug() ? $e->getMessage() : 'Ошибка базы данных';
}

$total = count($playlists);
$hiddenCount = 0;
$reportedCount = 0;
foreach ($playlists as $item) {
    if ((int) $item['is_hidden'] === 1) $hiddenCount++;
    if ((int) $item['report_count'] > 0) $reportedCount++;
}
$doneLabels = [
    'hide' => 'Плейлист скрыт из приложения',
    'unhide' => 'Плейлист снова виден',
    'delete' => 'Плейлист удалён',
    'ban' => 'Устройство забанено',
    'unban' => 'Устройство разбанено',
    'release_nick' => 'Ник освобождён',
];
?><!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>RetroRadio · Модерация</title>
<style>
:root{color-scheme:dark}*{box-sizing:border-box}
body{margin:0;background:#191626;color:#f3efff;font:15px/1.45 system-ui,-apple-system,"Segoe UI",sans-serif;padding:18px}
.wrap{max-width:920px;margin:0 auto;display:grid;gap:14px}
header{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px}
h1{font-size:21px;margin:0}
h2{font-size:17px;margin:0}
.stats{color:#b8afd6;font-size:14px}
.card{background:#242036;border:1px solid #3a3357;border-radius:14px;padding:14px;display:grid;gap:8px}
.card.hidden{opacity:.72;border-style:dashed}
.row{display:flex;flex-wrap:wrap;align-items:flex-start;justify-content:space-between;gap:10px}
.title{font-weight:700;font-size:17px;word-break:break-word}
.meta{color:#b8afd6;font-size:13px;word-break:break-word}
.desc{white-space:pre-wrap;word-break:break-word;color:#ddd5f7}
.badge{display:inline-block;padding:2px 8px;border-radius:999px;font-size:12px;background:#3a3357;margin-right:6px}
.badge.warn{background:#5a2a37;color:#ffc2cd}
.badge.ok{background:#24443a;color:#b8f0d8}
details{font-size:13px;color:#cfc6ec}
summary{cursor:pointer;color:#b8afd6}
.buttons{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
button{padding:8px 12px;border-radius:9px;border:1px solid #4a416e;background:#2d2845;color:#fff;font:inherit;cursor:pointer}
button.primary{background:#7c5cff;border-color:#7c5cff;font-weight:600}
button.danger{background:#5a2a37;border-color:#7d3a4b;color:#ffd7de}
button.link{background:transparent;border-color:transparent;color:#b8afd6;text-decoration:underline;padding:4px}
.notice{background:#24443a;color:#c9f7e2;border-radius:10px;padding:10px 12px}
.error{background:#5a2a37;color:#ffd7de;border-radius:10px;padding:10px 12px}
.tracks{padding-left:18px;margin:6px 0 0}
.empty{color:#b8afd6;text-align:center;padding:18px 10px}
.nick-row{display:flex;flex-wrap:wrap;align-items:flex-start;justify-content:space-between;gap:10px;padding-top:8px;border-top:1px solid #3a3357}
.nick-row:first-of-type{border-top:0;padding-top:0}
a{color:#c4b5ff}
</style></head><body><div class="wrap">
<header>
  <div><h1>Модерация</h1><div class="stats">Плейлистов: <?= $total ?> · скрыто: <?= $hiddenCount ?> · с жалобами: <?= $reportedCount ?> · ников: <?= count($nicknames) ?> · забанено устройств: <?= count($bannedDevices) ?></div></div>
  <form method="post" action="admin.php">
    <input type="hidden" name="action" value="logout"><input type="hidden" name="csrf" value="<?= h($csrf) ?>">
    <button class="link" type="submit">Выйти</button>
  </form>
</header>
<?php if ($flash !== '' && isset($doneLabels[$flash])): ?><div class="notice"><?= h($doneLabels[$flash]) ?></div><?php endif; ?>
<?php if ($error !== ''): ?><div class="error"><?= h($error) ?></div><?php endif; ?>
<?php if ($dbError !== ''): ?><div class="error"><?= h($dbError) ?></div><?php endif; ?>

<section class="card">
  <h2>Ники авторов</h2>
  <div class="meta">Уникальные имена публичных плейлистов. Если у устройства не осталось публичных плейлистов, ник освобождается автоматически. Если пользователь переустановил приложение и просит вернуть ник — освободите его здесь, после чего он сможет занять ник заново.</div>
  <?php if (!$nicknames): ?><div class="empty">Занятых ников пока нет.</div><?php endif; ?>
  <?php foreach ($nicknames as $nick):
      $nickDevice = (string) $nick['device_id'];
      $nickBanned = isset($bannedSet[$nickDevice]);
  ?>
    <div class="nick-row">
      <div>
        <div class="title"><?= h($nick['display_name']) ?>
          <?php if ($nickBanned): ?><span class="badge warn">устройство забанено</span><?php endif; ?>
        </div>
        <div class="meta">ключ: <?= h($nick['nickname_key']) ?> · устройство: <?= h($nickDevice) ?> · публичных плейлистов: <?= (int) $nick['playlist_count'] ?> · создан: <?= h(date('d.m.Y H:i', (int) $nick['created_at'])) ?></div>
      </div>
      <div class="buttons">
        <form method="post" action="admin.php" <?= admin_confirm('Освободить ник «' . $nick['display_name'] . '»? После этого его сможет занять любой пользователь.') ?>>
          <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
          <input type="hidden" name="nickname_key" value="<?= h($nick['nickname_key']) ?>">
          <input type="hidden" name="action" value="release_nick">
          <button class="primary" type="submit">Освободить ник</button>
        </form>
        <form method="post" action="admin.php" <?= admin_confirm(($nickBanned ? 'Разбанить' : 'Забанить') . ' устройство ' . $nickDevice . '?') ?>>
          <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
          <input type="hidden" name="device_id" value="<?= h($nickDevice) ?>">
          <?php if ($nickBanned): ?>
            <input type="hidden" name="action" value="unban"><button class="primary" type="submit">Разбанить</button>
          <?php else: ?>
            <input type="hidden" name="action" value="ban"><button class="danger" type="submit">Забанить устройство</button>
          <?php endif; ?>
        </form>
      </div>
    </div>
  <?php endforeach; ?>
</section>

<section class="card">
  <h2>Плейлисты</h2>
  <?php if (!$playlists): ?>
    <div class="empty">Плейлистов пока нет.</div>
  <?php endif; ?>
  <?php foreach ($playlists as $item):
      $hidden = (int) $item['is_hidden'] === 1;
      $itemBanned = isset($bannedSet[(string) $item['device_id']]);
      $tracks = json_decode((string) $item['tracks_json'], true);
      if (!is_array($tracks)) $tracks = [];
      $reports = $reportsByPlaylist[$item['id']] ?? [];
      $created = date('d.m.Y H:i', (int) $item['created_at']);
      $updated = date('d.m.Y H:i', (int) $item['updated_at']);
  ?>
    <article class="card<?= $hidden ? ' hidden' : '' ?>">
      <div class="row">
        <div>
          <div class="title"><?= h($item['title']) ?></div>
          <div class="meta">
            <?php if ($hidden): ?><span class="badge warn">скрыт</span><?php endif; ?>
            <?php if ($itemBanned): ?><span class="badge warn">устройство забанено</span><?php endif; ?>
            <?php if ((int) $item['report_count'] > 0): ?><span class="badge warn">жалоб: <?= (int) $item['report_count'] ?></span><?php endif; ?>
            id: <?= h($item['id']) ?> · автор: <?= h($item['author_name'] !== '' ? $item['author_name'] : '—') ?>
          </div>
          <div class="meta">треков: <?= (int) $item['track_count'] ?> · лайков: <?= (int) $item['like_count'] ?> · изменён: <?= h($updated) ?> · создан: <?= h($created) ?></div>
          <div class="meta">устройство: <?= h($item['device_id']) ?></div>
        </div>
        <div class="buttons">
          <form method="post" action="admin.php">
            <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
            <input type="hidden" name="id" value="<?= h($item['id']) ?>">
            <?php if ($hidden): ?>
              <input type="hidden" name="action" value="unhide"><button class="primary" type="submit">Вернуть</button>
            <?php else: ?>
              <input type="hidden" name="action" value="hide"><button type="submit">Скрыть</button>
            <?php endif; ?>
          </form>
          <form method="post" action="admin.php" <?= admin_confirm('Забанить устройство ' . $item['device_id'] . '?') ?>>
            <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
            <input type="hidden" name="device_id" value="<?= h($item['device_id']) ?>">
            <?php if ($itemBanned): ?>
              <input type="hidden" name="action" value="unban"><button class="primary" type="submit">Разбанить</button>
            <?php else: ?>
              <input type="hidden" name="action" value="ban"><button class="danger" type="submit">Забанить устройство</button>
            <?php endif; ?>
          </form>
          <form method="post" action="admin.php" <?= admin_confirm('Удалить плейлист «' . $item['title'] . '» безвозвратно?') ?>>
            <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
            <input type="hidden" name="id" value="<?= h($item['id']) ?>">
            <input type="hidden" name="action" value="delete">
            <button class="danger" type="submit">Удалить</button>
          </form>
        </div>
      </div>
      <?php if ((string) $item['description'] !== ''): ?><div class="desc"><?= h($item['description']) ?></div><?php endif; ?>
      <?php if ($reports): ?>
        <details open>
          <summary>Жалобы (<?= count($reports) ?>)</summary>
          <ul class="tracks">
            <?php foreach ($reports as $report): ?>
              <li><?= h(date('d.m.Y H:i', (int) $report['created_at'])) ?> — <?= h($report['reason'] !== '' ? $report['reason'] : 'без комментария') ?></li>
            <?php endforeach; ?>
          </ul>
        </details>
      <?php endif; ?>
      <details>
        <summary>Треки (<?= count($tracks) ?>)</summary>
        <ol class="tracks">
          <?php foreach ($tracks as $track): ?>
            <li><?= h(($track['title'] ?? '') . ' — ' . ($track['game'] ?? '')) ?></li>
          <?php endforeach; ?>
        </ol>
      </details>
    </article>
  <?php endforeach; ?>
</section>

<?php if ($bannedDevices): ?>
<section class="card">
  <h2>Забаненные устройства</h2>
  <div class="meta">Забаненное устройство не может публиковать, изменять плейлисты, ставить лайки и отправлять жалобы.</div>
  <?php foreach ($bannedDevices as $banned): ?>
    <div class="nick-row">
      <div>
        <div class="title"><?= h($banned['device_id']) ?></div>
        <div class="meta">забанен: <?= h(date('d.m.Y H:i', (int) $banned['created_at'])) ?><?= (string) $banned['reason'] !== '' ? ' · причина: ' . h($banned['reason']) : '' ?></div>
      </div>
      <form method="post" action="admin.php" <?= admin_confirm('Разбанить устройство ' . $banned['device_id'] . '?') ?>>
        <input type="hidden" name="csrf" value="<?= h($csrf) ?>">
        <input type="hidden" name="device_id" value="<?= h($banned['device_id']) ?>">
        <input type="hidden" name="action" value="unban">
        <button class="primary" type="submit">Разбанить</button>
      </form>
    </div>
  <?php endforeach; ?>
</section>
<?php endif; ?>
</div></body></html>
