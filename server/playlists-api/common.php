<?php
declare(strict_types=1);

if (!defined('RR_API')) {
    http_response_code(403);
    exit;
}

/** Shared helpers for index.php / admin.php / migrate.php. */

const RR_MAX_TRACKS = 500;
const RR_MAX_TITLE = 80;
const RR_MAX_AUTHOR = 40;
const RR_MAX_DESCRIPTION = 500;
const RR_MAX_PLAYLISTS_PER_DEVICE = 50;
const RR_MAX_PLAYLISTS_TOTAL = 500;
const RR_LEGACY_DEVICE = 'legacy-author';
const RR_LEGACY_NICKNAME = 'DuckWader';

function rr_fail(int $status, string $code): void
{
    if (!headers_sent()) {
        http_response_code($status);
        header('Content-Type: application/json; charset=utf-8');
        header('Cache-Control: no-store');
    }
    echo json_encode(['error' => $code], JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

function rr_now(): int
{
    return time();
}

function rr_debug(): bool
{
    return defined('RR_DEBUG') && RR_DEBUG;
}

function rr_db(): PDO
{
    static $pdo = null;
    if ($pdo instanceof PDO) return $pdo;
    $dsn = 'mysql:host=' . DB_HOST . ';dbname=' . DB_NAME . ';charset=utf8mb4';
    $pdo = new PDO($dsn, DB_USER, DB_PASS, [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES => false,
    ]);
    rr_ensure_schema($pdo);
    return $pdo;
}

function rr_ensure_schema(PDO $pdo): void
{
    $pdo->exec("CREATE TABLE IF NOT EXISTS playlists (
        id VARCHAR(24) NOT NULL PRIMARY KEY,
        title VARCHAR(120) NOT NULL,
        description VARCHAR(1000) NOT NULL DEFAULT '',
        cover VARCHAR(512) NOT NULL DEFAULT '',
        author_name VARCHAR(80) NOT NULL DEFAULT '',
        owner_token_hash CHAR(64) NOT NULL,
        device_id VARCHAR(64) NOT NULL,
        is_public TINYINT(1) NOT NULL DEFAULT 1,
        is_hidden TINYINT(1) NOT NULL DEFAULT 0,
        tracks_json MEDIUMTEXT NOT NULL,
        track_count INT NOT NULL DEFAULT 0,
        created_at BIGINT NOT NULL,
        updated_at BIGINT NOT NULL,
        INDEX idx_public (is_public, is_hidden, created_at),
        INDEX idx_device (device_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");

    $pdo->exec("CREATE TABLE IF NOT EXISTS playlist_likes (
        playlist_id VARCHAR(24) NOT NULL,
        device_id VARCHAR(64) NOT NULL,
        created_at BIGINT NOT NULL,
        PRIMARY KEY (playlist_id, device_id),
        INDEX idx_likes_device (device_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");

    $pdo->exec("CREATE TABLE IF NOT EXISTS playlist_reports (
        playlist_id VARCHAR(24) NOT NULL,
        device_id VARCHAR(64) NOT NULL,
        reason VARCHAR(300) NOT NULL DEFAULT '',
        created_at BIGINT NOT NULL,
        PRIMARY KEY (playlist_id, device_id),
        INDEX idx_reports_playlist (playlist_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");

    $pdo->exec("CREATE TABLE IF NOT EXISTS nicknames (
        nickname_key VARCHAR(160) NOT NULL PRIMARY KEY,
        display_name VARCHAR(80) NOT NULL,
        device_id VARCHAR(64) NOT NULL,
        created_at BIGINT NOT NULL,
        INDEX idx_nickname_device (device_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");

    $pdo->exec("CREATE TABLE IF NOT EXISTS banned_devices (
        device_id VARCHAR(64) NOT NULL PRIMARY KEY,
        reason VARCHAR(300) NOT NULL DEFAULT '',
        created_at BIGINT NOT NULL
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");

    $pdo->exec("CREATE TABLE IF NOT EXISTS app_meta (
        k VARCHAR(64) NOT NULL PRIMARY KEY,
        v VARCHAR(255) NOT NULL
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");

    $flag = $pdo->prepare("SELECT v FROM app_meta WHERE k = 'legacy_nickname_reserved'");
    $flag->execute();
    if ($flag->fetchColumn() === false) {
        $reserve = $pdo->prepare(
            'INSERT IGNORE INTO nicknames (nickname_key, display_name, device_id, created_at)
             VALUES (?, ?, ?, ?)'
        );
        $reserve->execute([
            rr_normalize_nickname(RR_LEGACY_NICKNAME),
            RR_LEGACY_NICKNAME,
            RR_LEGACY_DEVICE,
            rr_now(),
        ]);
        $pdo->prepare("INSERT IGNORE INTO app_meta (k, v) VALUES ('legacy_nickname_reserved', '1')")
            ->execute();
    }
}

function rr_normalize_nickname(string $value): string
{
    $value = trim((string) preg_replace('/\s+/u', ' ', $value));
    if ($value === '') return '';
    return function_exists('mb_strtolower') ? mb_strtolower($value, 'UTF-8') : strtolower($value);
}

function rr_is_banned(PDO $pdo, string $deviceId): bool
{
    $stmt = $pdo->prepare('SELECT 1 FROM banned_devices WHERE device_id = ?');
    $stmt->execute([$deviceId]);
    return (bool) $stmt->fetchColumn();
}

function rr_require_not_banned(PDO $pdo, string $deviceId): void
{
    if (rr_is_banned($pdo, $deviceId)) rr_fail(403, 'banned');
}

function rr_assert_nickname_available(PDO $pdo, string $deviceId, string $nickname): string
{
    $key = rr_normalize_nickname($nickname);
    if ($key === '') rr_fail(400, 'author_name');
    $stmt = $pdo->prepare('SELECT device_id FROM nicknames WHERE nickname_key = ?');
    $stmt->execute([$key]);
    $owner = $stmt->fetchColumn();
    if ($owner !== false && (string) $owner !== $deviceId) rr_fail(409, 'nickname_taken');
    return $key;
}

function rr_claim_nickname(PDO $pdo, string $deviceId, string $nickname): string
{
    $key = rr_assert_nickname_available($pdo, $deviceId, $nickname);
    $now = rr_now();
    try {
        $insert = $pdo->prepare(
            'INSERT INTO nicknames (nickname_key, display_name, device_id, created_at)
             VALUES (?, ?, ?, ?)'
        );
        $insert->execute([$key, $nickname, $deviceId, $now]);
    } catch (PDOException $error) {
        $check = $pdo->prepare('SELECT device_id FROM nicknames WHERE nickname_key = ?');
        $check->execute([$key]);
        $owner = $check->fetchColumn();
        if ($owner === false) throw $error;
        if ((string) $owner !== $deviceId) rr_fail(409, 'nickname_taken');
    }
    $update = $pdo->prepare(
        'UPDATE nicknames SET display_name = ? WHERE nickname_key = ? AND device_id = ?'
    );
    $update->execute([$nickname, $key, $deviceId]);
    return $key;
}

function rr_release_unused_nicknames(PDO $pdo, string $deviceId): void
{
    $active = [];
    $stmt = $pdo->prepare(
        'SELECT author_name FROM playlists WHERE device_id = ? AND is_public = 1'
    );
    $stmt->execute([$deviceId]);
    foreach ($stmt->fetchAll() as $row) {
        $key = rr_normalize_nickname((string) ($row['author_name'] ?? ''));
        if ($key !== '') $active[$key] = true;
    }
    $claims = $pdo->prepare('SELECT nickname_key FROM nicknames WHERE device_id = ?');
    $claims->execute([$deviceId]);
    $delete = $pdo->prepare('DELETE FROM nicknames WHERE nickname_key = ? AND device_id = ?');
    foreach ($claims->fetchAll() as $row) {
        $key = (string) $row['nickname_key'];
        if (!isset($active[$key])) $delete->execute([$key, $deviceId]);
    }
}

function rr_strlen(string $value): int
{
    return function_exists('mb_strlen') ? (int) mb_strlen($value, 'UTF-8') : strlen($value);
}

function rr_clean_text($value, int $max, string $code): string
{
    if (!is_string($value)) rr_fail(400, $code);
    if ($value !== '' && !preg_match('//u', $value)) rr_fail(400, $code);
    $value = preg_replace('/[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]+/u', ' ', $value);
    if ($value === null) rr_fail(400, $code);
    $value = trim($value);
    if (rr_strlen($value) > $max) rr_fail(400, $code);
    return $value;
}

function rr_plain_text($value, int $max, string $code): string
{
    $value = rr_clean_text($value, $max, $code);
    if (rr_strlen($value) > $max) rr_fail(400, $code);
    return $value;
}

function rr_valid_device_id($value): string
{
    if (!is_string($value) || !preg_match('/^[A-Za-z0-9._-]{8,64}$/', $value)) {
        rr_fail(400, 'device_id');
    }
    return $value;
}

function rr_is_vizzed_url(string $url, bool $audio): bool
{
    if ($url === '' || strlen($url) > 600) return false;
    $parts = parse_url($url);
    if (!is_array($parts)) return false;
    if (strtolower($parts['scheme'] ?? '') !== 'https') return false;
    $host = strtolower($parts['host'] ?? '');
    if ($host !== 'www.vizzed.com' && $host !== 'vizzed.com') return false;
    if (isset($parts['port']) && (int) $parts['port'] !== 443) return false;
    if (isset($parts['user']) || isset($parts['pass'])) return false;
    $path = $parts['path'] ?? '';
    if ($audio) return (bool) preg_match('/\.mp3$/i', $path);
    return (bool) preg_match('/\.(png|jpe?g|webp|gif)$/i', $path);
}

function rr_clean_cover($value): string
{
    if ($value === null || $value === '') return '';
    if (!is_string($value)) rr_fail(400, 'cover');
    $value = trim($value);
    if ($value === '') return '';
    if (!rr_is_vizzed_url($value, false)) rr_fail(400, 'cover');
    return $value;
}

function rr_clean_tracks($tracks): array
{
    if (!is_array($tracks) || !array_is_list($tracks)) rr_fail(400, 'tracks');
    $count = count($tracks);
    if ($count < 1 || $count > RR_MAX_TRACKS) rr_fail(400, 'tracks');

    $result = [];
    $seen = [];
    foreach ($tracks as $track) {
        if (!is_array($track)) rr_fail(400, 'tracks');
        $id = $track['id'] ?? '';
        if (is_int($id)) $id = (string) $id;
        if (!is_string($id) || !preg_match('/^[0-9]{1,12}$/', $id)) rr_fail(400, 'tracks');
        if (isset($seen[$id])) rr_fail(400, 'duplicate_track');
        $seen[$id] = true;

        $audio = isset($track['audio']) && is_string($track['audio']) ? trim($track['audio']) : '';
        if (!rr_is_vizzed_url($audio, true)) rr_fail(400, 'tracks');

        $title = rr_clean_text($track['title'] ?? '', 300, 'tracks');
        if ($title === '') rr_fail(400, 'tracks');
        $game = rr_clean_text($track['game'] ?? '', 200, 'tracks');
        $gameId = rr_clean_text($track['gameId'] ?? '', 32, 'tracks');
        $platform = rr_clean_text($track['platform'] ?? '', 16, 'tracks');
        $artist = rr_clean_text($track['artist'] ?? '', 200, 'tracks');

        $seconds = $track['seconds'] ?? 0;
        if (!is_int($seconds) && !(is_string($seconds) && ctype_digit($seconds))) $seconds = 0;
        $seconds = max(0, min(3600, (int) $seconds));

        $artwork = isset($track['artwork']) && is_string($track['artwork']) ? trim($track['artwork']) : '';
        if ($artwork !== '' && !rr_is_vizzed_url($artwork, false)) $artwork = '';

        $rating = isset($track['rating']) && is_string($track['rating']) ? trim($track['rating']) : '';
        if (!preg_match('/^[0-5](\.[0-9]{1,2})?$/', $rating)) $rating = '';

        $result[] = [
            'id' => $id,
            'title' => $title,
            'game' => $game,
            'gameId' => $gameId,
            'platform' => $platform,
            'artist' => $artist,
            'seconds' => $seconds,
            'audio' => $audio,
            'artwork' => $artwork,
            'rating' => $rating,
        ];
    }
    return $result;
}

function rr_playlist_fields(array $row, bool $withTracks = true): array
{
    $tracks = json_decode((string) $row['tracks_json'], true);
    if (!is_array($tracks)) $tracks = [];
    $out = [
        'id' => (string) $row['id'],
        'title' => (string) $row['title'],
        'description' => (string) $row['description'],
        'cover' => (string) $row['cover'],
        'author_name' => (string) ($row['author_name'] ?? ''),
        'track_count' => (int) $row['track_count'],
        'like_count' => isset($row['like_count']) ? (int) $row['like_count'] : 0,
        'liked' => !empty($row['liked']),
        'created_at' => isset($row['created_at']) ? (int) $row['created_at'] : 0,
        'updated_at' => (int) $row['updated_at'],
    ];
    if ($withTracks) $out['tracks'] = $tracks;
    return $out;
}

function rr_fetch_playlist(PDO $pdo, string $id, string $deviceId = ''): ?array
{
    $sql = "SELECT p.*,
                   (SELECT COUNT(*) FROM playlist_likes l WHERE l.playlist_id = p.id) AS like_count,
                   EXISTS(SELECT 1 FROM playlist_likes l2 WHERE l2.playlist_id = p.id AND l2.device_id = ?) AS liked
            FROM playlists p
            WHERE p.id = ? AND p.is_public = 1 AND p.is_hidden = 0";
    $stmt = $pdo->prepare($sql);
    $stmt->execute([$deviceId, $id]);
    $row = $stmt->fetch();
    return $row ?: null;
}

function rr_owner_token(): string
{
    return bin2hex(random_bytes(24));
}

function rr_token_hash(string $token): string
{
    return hash('sha256', $token);
}

function rr_verify_owner(array $row, string $token): void
{
    if ($token === '' || !hash_equals((string) $row['owner_token_hash'], rr_token_hash($token))) {
        rr_fail(403, 'forbidden');
    }
}
