<?php
declare(strict_types=1);

// One-time import of the legacy author playlists (md1, museum).
// Upload together with seed.json, open once with ?key=MIGRATE_KEY, then delete both files.
define('RR_API', true);
require __DIR__ . '/config.php';
require __DIR__ . '/common.php';

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');

$key = isset($_GET['key']) && is_string($_GET['key']) ? $_GET['key'] : '';
if (!hash_equals(MIGRATE_KEY, $key)) {
    http_response_code(403);
    echo json_encode(['error' => 'forbidden']);
    exit;
}

try {
    $pdo = rr_db();
    $raw = file_get_contents(__DIR__ . '/seed.json');
    if ($raw === false) throw new RuntimeException('seed.json missing');
    $seed = json_decode($raw, true);
    if (!is_array($seed) || !isset($seed['playlists']) || !is_array($seed['playlists'])) {
        throw new RuntimeException('bad seed');
    }

    $imported = [];
    $baseTime = rr_now() - 100;
    foreach ($seed['playlists'] as $index => $playlist) {
        if (!is_array($playlist)) throw new RuntimeException('bad playlist');
        $id = (string) ($playlist['id'] ?? '');
        if (!preg_match('/^[A-Za-z0-9_-]{1,24}$/', $id)) throw new RuntimeException('bad id');
        $title = rr_clean_text($playlist['title'] ?? '', RR_MAX_TITLE, 'title');
        if ($title === '') throw new RuntimeException('empty title');
        $description = rr_clean_text($playlist['description'] ?? '', RR_MAX_DESCRIPTION, 'description');
        $cover = rr_clean_cover($playlist['cover'] ?? '');
        $tracks = rr_clean_tracks($playlist['tracks'] ?? null);
        if ($cover === '') $cover = rr_derive_cover($tracks);
        $author = rr_clean_text($playlist['author_name'] ?? 'DuckWader', RR_MAX_AUTHOR, 'author_name');
        if ($author === '') $author = 'DuckWader';

        $tracksJson = json_encode($tracks, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
        $now = $baseTime + $index;
        $tokenHash = rr_token_hash(bin2hex(random_bytes(32)));

        $stmt = $pdo->prepare(
            'INSERT INTO playlists
                (id, title, description, cover, author_name, owner_token_hash, device_id,
                 is_public, is_hidden, tracks_json, track_count, created_at, updated_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, 1, 0, ?, ?, ?, ?)
             ON DUPLICATE KEY UPDATE
                title = VALUES(title), description = VALUES(description), cover = VALUES(cover),
                author_name = VALUES(author_name), tracks_json = VALUES(tracks_json),
                track_count = VALUES(track_count), is_public = 1, is_hidden = 0, updated_at = VALUES(updated_at)'
        );
        $stmt->execute([$id, $title, $description, $cover, $author, $tokenHash, 'legacy-author', $tracksJson, count($tracks), $now, $now]);
        $imported[] = ['id' => $id, 'title' => $title, 'tracks' => count($tracks)];
    }
    echo json_encode(['ok' => true, 'imported' => $imported], JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
} catch (Throwable $error) {
    http_response_code(500);
    echo json_encode(['error' => 'server', 'detail' => rr_debug() ? $error->getMessage() : null]);
}
