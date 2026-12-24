<?php
declare(strict_types=1);

define('RR_API', true);
require __DIR__ . '/config.php';
require __DIR__ . '/common.php';

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
header('X-Content-Type-Options: nosniff');

if (rr_debug()) {
    ini_set('display_errors', '1');
    error_reporting(E_ALL);
} else {
    ini_set('display_errors', '0');
}

$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';
if ($method === 'OPTIONS') {
    http_response_code(204);
    exit;
}

function rr_json_out(int $status, array $payload): void
{
    http_response_code($status);
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

function rr_body(): array
{
    $raw = file_get_contents('php://input');
    if ($raw === false) rr_fail(400, 'body');
    if (strlen($raw) > 1_200_000) rr_fail(413, 'too_large');
    if (trim($raw) === '') return [];
    $data = json_decode($raw, true);
    if (!is_array($data)) rr_fail(400, 'json');
    return $data;
}

function rr_body_token(array $body): string
{
    $header = $_SERVER['HTTP_X_OWNER_TOKEN'] ?? '';
    $token = is_string($header) && $header !== '' ? $header : ($body['owner_token'] ?? '');
    if (!is_string($token) || strlen($token) < 16 || strlen($token) > 128) rr_fail(403, 'forbidden');
    return $token;
}

function rr_playlist_id($value): string
{
    if (!is_string($value) || !preg_match('/^[A-Za-z0-9_-]{1,24}$/', $value)) rr_fail(400, 'id');
    return $value;
}

function rr_derive_cover(array $tracks, string $fallback = ''): string
{
    foreach ($tracks as $track) {
        if (!empty($track['artwork'])) return (string) $track['artwork'];
    }
    return $fallback;
}

try {
    $pdo = rr_db();
    $action = isset($_GET['action']) && is_string($_GET['action']) ? $_GET['action'] : '';
    $deviceParam = isset($_GET['device_id']) && is_string($_GET['device_id']) ? $_GET['device_id'] : '';
    if ($deviceParam !== '') rr_valid_device_id($deviceParam);

    if ($action === 'health') {
        $pdo->query('SELECT 1');
        rr_json_out(200, ['ok' => true, 'version' => 2]);
    }

    if ($action === 'check_nickname') {
        if ($method !== 'POST' && $method !== 'GET') rr_fail(405, 'method');
        $body = $method === 'POST' ? rr_body() : $_GET;
        $deviceId = rr_valid_device_id($body['device_id'] ?? '');
        rr_require_not_banned($pdo, $deviceId);
        $authorName = rr_clean_text($body['author_name'] ?? '', RR_MAX_AUTHOR, 'author_name');
        if ($authorName === '') rr_fail(400, 'author_name');
        rr_assert_nickname_available($pdo, $deviceId, $authorName);
        rr_json_out(200, ['ok' => true, 'available' => true, 'author_name' => $authorName]);
    }

    if ($action === 'set_author') {
        if ($method !== 'POST') rr_fail(405, 'method');
        $body = rr_body();
        $deviceId = rr_valid_device_id($body['device_id'] ?? '');
        rr_require_not_banned($pdo, $deviceId);
        $authorName = rr_clean_text($body['author_name'] ?? '', RR_MAX_AUTHOR, 'author_name');

        $countStmt = $pdo->prepare(
            'SELECT COUNT(*) FROM playlists WHERE device_id = ? AND is_public = 1'
        );
        $countStmt->execute([$deviceId]);
        $publicCount = (int) $countStmt->fetchColumn();

        if ($authorName === '') {
            if ($publicCount > 0) rr_fail(400, 'author_name');
            $pdo->beginTransaction();
            try {
                rr_release_unused_nicknames($pdo, $deviceId);
                $pdo->commit();
            } catch (Throwable $error) {
                if ($pdo->inTransaction()) $pdo->rollBack();
                throw $error;
            }
            rr_json_out(200, ['ok' => true, 'author_name' => '', 'updated_count' => 0]);
        }

        rr_assert_nickname_available($pdo, $deviceId, $authorName);
        if ($publicCount === 0) {
            rr_json_out(200, [
                'ok' => true,
                'author_name' => $authorName,
                'updated_count' => 0,
            ]);
        }

        $now = rr_now();
        $pdo->beginTransaction();
        try {
            rr_claim_nickname($pdo, $deviceId, $authorName);
            $update = $pdo->prepare(
                'UPDATE playlists SET author_name = ?, updated_at = ?
                 WHERE device_id = ? AND is_public = 1'
            );
            $update->execute([$authorName, $now, $deviceId]);
            rr_release_unused_nicknames($pdo, $deviceId);
            $pdo->commit();
        } catch (Throwable $error) {
            if ($pdo->inTransaction()) $pdo->rollBack();
            throw $error;
        }
        rr_json_out(200, [
            'ok' => true,
            'author_name' => $authorName,
            'updated_count' => $publicCount,
            'updated_at' => $now,
        ]);
    }

    if ($action === 'list') {
        if ($method !== 'GET') rr_fail(405, 'method');
        $stmt = $pdo->prepare(
            "SELECT p.*,
                    (SELECT COUNT(*) FROM playlist_likes l WHERE l.playlist_id = p.id) AS like_count,
                    EXISTS(SELECT 1 FROM playlist_likes l2 WHERE l2.playlist_id = p.id AND l2.device_id = ?) AS liked
             FROM playlists p
             WHERE p.is_public = 1 AND p.is_hidden = 0
             ORDER BY p.created_at ASC, p.id ASC
             LIMIT 200"
        );
        $stmt->execute([$deviceParam]);
        $playlists = [];
        foreach ($stmt->fetchAll() as $row) {
            $playlists[] = rr_playlist_fields($row, true);
        }
        rr_json_out(200, ['playlists' => $playlists, 'server_time' => rr_now()]);
    }

    if ($action === 'get') {
        if ($method !== 'GET') rr_fail(405, 'method');
        $id = rr_playlist_id($_GET['id'] ?? '');
        $row = rr_fetch_playlist($pdo, $id, $deviceParam);
        if (!$row) rr_fail(404, 'not_found');
        rr_json_out(200, ['playlist' => rr_playlist_fields($row, true), 'server_time' => rr_now()]);
    }

    if ($action === 'create') {
        if ($method !== 'POST') rr_fail(405, 'method');
        $body = rr_body();
        $deviceId = rr_valid_device_id($body['device_id'] ?? '');
        rr_require_not_banned($pdo, $deviceId);
        $title = rr_clean_text($body['title'] ?? '', RR_MAX_TITLE, 'title');
        if ($title === '') rr_fail(400, 'title');
        $description = rr_clean_text($body['description'] ?? '', RR_MAX_DESCRIPTION, 'description');
        $authorName = rr_clean_text($body['author_name'] ?? '', RR_MAX_AUTHOR, 'author_name');
        if ($authorName === '') rr_fail(400, 'author_name');
        $cover = rr_clean_cover($body['cover'] ?? '');
        $tracks = rr_clean_tracks($body['tracks'] ?? null);
        if ($cover === '') $cover = rr_derive_cover($tracks);

        rr_assert_nickname_available($pdo, $deviceId, $authorName);

        $countStmt = $pdo->prepare('SELECT COUNT(*) FROM playlists WHERE device_id = ?');
        $countStmt->execute([$deviceId]);
        if ((int) $countStmt->fetchColumn() >= RR_MAX_PLAYLISTS_PER_DEVICE) rr_fail(429, 'limit_device');
        $total = (int) $pdo->query('SELECT COUNT(*) FROM playlists')->fetchColumn();
        if ($total >= RR_MAX_PLAYLISTS_TOTAL) rr_fail(429, 'limit_total');

        $id = '';
        for ($attempt = 0; $attempt < 6; $attempt++) {
            $candidate = bin2hex(random_bytes(8));
            $check = $pdo->prepare('SELECT 1 FROM playlists WHERE id = ?');
            $check->execute([$candidate]);
            if (!$check->fetchColumn()) {
                $id = $candidate;
                break;
            }
        }
        if ($id === '') rr_fail(500, 'id');

        $token = rr_owner_token();
        $now = rr_now();
        $tracksJson = json_encode($tracks, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
        if ($tracksJson === false) rr_fail(500, 'tracks');

        $pdo->beginTransaction();
        try {
            rr_claim_nickname($pdo, $deviceId, $authorName);
            $stmt = $pdo->prepare(
                'INSERT INTO playlists
                    (id, title, description, cover, author_name, owner_token_hash, device_id,
                     is_public, is_hidden, tracks_json, track_count, created_at, updated_at)
                 VALUES (?, ?, ?, ?, ?, ?, ?, 1, 0, ?, ?, ?, ?)'
            );
            $stmt->execute([
                $id, $title, $description, $cover, $authorName, rr_token_hash($token), $deviceId,
                $tracksJson, count($tracks), $now, $now,
            ]);
            rr_release_unused_nicknames($pdo, $deviceId);
            $pdo->commit();
        } catch (Throwable $error) {
            if ($pdo->inTransaction()) $pdo->rollBack();
            throw $error;
        }
        $row = rr_fetch_playlist($pdo, $id, $deviceId);
        rr_json_out(200, [
            'playlist' => rr_playlist_fields($row, true),
            'owner_token' => $token,
            'server_time' => rr_now(),
        ]);
    }

    if ($action === 'update') {
        if ($method !== 'POST' && $method !== 'PUT') rr_fail(405, 'method');
        $body = rr_body();
        $id = rr_playlist_id($_GET['id'] ?? ($body['id'] ?? ''));
        $stmt = $pdo->prepare('SELECT * FROM playlists WHERE id = ? AND is_public = 1');
        $stmt->execute([$id]);
        $row = $stmt->fetch();
        if (!$row) rr_fail(404, 'not_found');
        rr_verify_owner($row, rr_body_token($body));
        $ownerDevice = (string) $row['device_id'];
        rr_require_not_banned($pdo, $ownerDevice);

        $title = $row['title'];
        $description = $row['description'];
        $authorName = $row['author_name'];
        $cover = $row['cover'];
        $tracksJson = $row['tracks_json'];
        $trackCount = (int) $row['track_count'];
        $authorChanged = array_key_exists('author_name', $body);

        if (array_key_exists('title', $body)) {
            $title = rr_clean_text($body['title'], RR_MAX_TITLE, 'title');
            if ($title === '') rr_fail(400, 'title');
        }
        if (array_key_exists('description', $body)) {
            $description = rr_clean_text($body['description'], RR_MAX_DESCRIPTION, 'description');
        }
        if ($authorChanged) {
            $authorName = rr_clean_text($body['author_name'], RR_MAX_AUTHOR, 'author_name');
            if ($authorName === '') rr_fail(400, 'author_name');
            rr_assert_nickname_available($pdo, $ownerDevice, $authorName);
        }
        if (array_key_exists('cover', $body)) {
            $cover = rr_clean_cover($body['cover']);
        }
        if (array_key_exists('tracks', $body)) {
            $tracks = rr_clean_tracks($body['tracks']);
            $encoded = json_encode($tracks, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
            if ($encoded === false) rr_fail(500, 'tracks');
            $tracksJson = $encoded;
            $trackCount = count($tracks);
            if ($cover === '') $cover = rr_derive_cover($tracks);
        }
        $deviceId = '';
        if (isset($body['device_id'])) $deviceId = rr_valid_device_id($body['device_id']);

        $now = rr_now();
        $pdo->beginTransaction();
        try {
            if ($authorChanged) rr_claim_nickname($pdo, $ownerDevice, $authorName);
            $stmt = $pdo->prepare(
                'UPDATE playlists SET title = ?, description = ?, cover = ?, author_name = ?,
                        tracks_json = ?, track_count = ?, updated_at = ? WHERE id = ?'
            );
            $stmt->execute([$title, $description, $cover, $authorName, $tracksJson, $trackCount, $now, $id]);
            if ($authorChanged) rr_release_unused_nicknames($pdo, $ownerDevice);
            $pdo->commit();
        } catch (Throwable $error) {
            if ($pdo->inTransaction()) $pdo->rollBack();
            throw $error;
        }
        $updated = rr_fetch_playlist($pdo, $id, $deviceId);
        rr_json_out(200, ['playlist' => rr_playlist_fields($updated, true), 'server_time' => rr_now()]);
    }

    if ($action === 'delete') {
        if ($method !== 'POST' && $method !== 'DELETE') rr_fail(405, 'method');
        $body = rr_body();
        $id = rr_playlist_id($_GET['id'] ?? ($body['id'] ?? ''));
        $stmt = $pdo->prepare('SELECT * FROM playlists WHERE id = ?');
        $stmt->execute([$id]);
        $row = $stmt->fetch();
        if (!$row) rr_fail(404, 'not_found');
        rr_verify_owner($row, rr_body_token($body));

        $ownerDevice = (string) $row['device_id'];
        rr_require_not_banned($pdo, $ownerDevice);
        $pdo->beginTransaction();
        try {
            $pdo->prepare('DELETE FROM playlist_likes WHERE playlist_id = ?')->execute([$id]);
            $pdo->prepare('DELETE FROM playlist_reports WHERE playlist_id = ?')->execute([$id]);
            $pdo->prepare('DELETE FROM playlists WHERE id = ?')->execute([$id]);
            rr_release_unused_nicknames($pdo, $ownerDevice);
            $pdo->commit();
        } catch (Throwable $error) {
            if ($pdo->inTransaction()) $pdo->rollBack();
            throw $error;
        }
        rr_json_out(200, ['ok' => true, 'deleted' => $id]);
    }

    if ($action === 'like') {
        if ($method !== 'POST') rr_fail(405, 'method');
        $body = rr_body();
        $id = rr_playlist_id($_GET['id'] ?? ($body['id'] ?? ''));
        $deviceId = rr_valid_device_id($body['device_id'] ?? '');
        rr_require_not_banned($pdo, $deviceId);
        $row = rr_fetch_playlist($pdo, $id, $deviceId);
        if (!$row) rr_fail(404, 'not_found');

        $liked = $row['liked'];
        if (array_key_exists('liked', $body)) {
            if (!is_bool($body['liked'])) rr_fail(400, 'liked');
            $liked = $body['liked'];
        } else {
            $liked = empty($row['liked']);
        }
        if ($liked) {
            $stmt = $pdo->prepare('INSERT IGNORE INTO playlist_likes (playlist_id, device_id, created_at) VALUES (?, ?, ?)');
            $stmt->execute([$id, $deviceId, rr_now()]);
        } else {
            $stmt = $pdo->prepare('DELETE FROM playlist_likes WHERE playlist_id = ? AND device_id = ?');
            $stmt->execute([$id, $deviceId]);
        }
        $countStmt = $pdo->prepare('SELECT COUNT(*) FROM playlist_likes WHERE playlist_id = ?');
        $countStmt->execute([$id]);
        rr_json_out(200, [
            'id' => $id,
            'liked' => $liked,
            'like_count' => (int) $countStmt->fetchColumn(),
        ]);
    }

    if ($action === 'report') {
        if ($method !== 'POST') rr_fail(405, 'method');
        $body = rr_body();
        $id = rr_playlist_id($_GET['id'] ?? ($body['id'] ?? ''));
        $deviceId = rr_valid_device_id($body['device_id'] ?? '');
        rr_require_not_banned($pdo, $deviceId);
        $reason = rr_clean_text($body['reason'] ?? '', 300, 'reason');
        $row = rr_fetch_playlist($pdo, $id, $deviceId);
        if (!$row) rr_fail(404, 'not_found');
        $stmt = $pdo->prepare(
            'INSERT INTO playlist_reports (playlist_id, device_id, reason, created_at)
             VALUES (?, ?, ?, ?)
             ON DUPLICATE KEY UPDATE reason = VALUES(reason), created_at = VALUES(created_at)'
        );
        $stmt->execute([$id, $deviceId, $reason, rr_now()]);
        rr_json_out(200, ['ok' => true]);
    }

    rr_fail(404, 'unknown_action');
} catch (Throwable $error) {
    if (rr_debug()) {
        rr_json_out(500, ['error' => 'server', 'detail' => $error->getMessage()]);
    }
    rr_json_out(500, ['error' => 'server']);
}
