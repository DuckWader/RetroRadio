-- RetroRadio community playlists schema (MySQL / MariaDB, InfinityFree).
-- Tables are also created automatically by common.php on the first request.

CREATE TABLE IF NOT EXISTS playlists (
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS playlist_likes (
  playlist_id VARCHAR(24) NOT NULL,
  device_id VARCHAR(64) NOT NULL,
  created_at BIGINT NOT NULL,
  PRIMARY KEY (playlist_id, device_id),
  INDEX idx_likes_device (device_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS playlist_reports (
  playlist_id VARCHAR(24) NOT NULL,
  device_id VARCHAR(64) NOT NULL,
  reason VARCHAR(300) NOT NULL DEFAULT '',
  created_at BIGINT NOT NULL,
  PRIMARY KEY (playlist_id, device_id),
  INDEX idx_reports_playlist (playlist_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Unique author nicknames (normalized key + display form + owning device).
CREATE TABLE IF NOT EXISTS nicknames (
  nickname_key VARCHAR(160) NOT NULL PRIMARY KEY,
  display_name VARCHAR(80) NOT NULL,
  device_id VARCHAR(64) NOT NULL,
  created_at BIGINT NOT NULL,
  INDEX idx_nickname_device (device_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Devices blocked from publishing/editing/liking/reporting.
CREATE TABLE IF NOT EXISTS banned_devices (
  device_id VARCHAR(64) NOT NULL PRIMARY KEY,
  reason VARCHAR(300) NOT NULL DEFAULT '',
  created_at BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Internal one-time migration flags.
CREATE TABLE IF NOT EXISTS app_meta (
  k VARCHAR(64) NOT NULL PRIMARY KEY,
  v VARCHAR(255) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- DuckWader is reserved for the migrated legacy author.
INSERT IGNORE INTO nicknames (nickname_key, display_name, device_id, created_at)
VALUES ('duckwader', 'DuckWader', 'legacy-author', UNIX_TIMESTAMP());
INSERT IGNORE INTO app_meta (k, v) VALUES ('legacy_nickname_reserved', '1');
