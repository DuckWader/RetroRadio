<?php
// Copy this file to config.php on the hosting and fill in the real values.
// Never commit the real config.php (it is listed in .gitignore).
if (!defined('RR_API')) { http_response_code(403); exit; }

const DB_HOST = 'sqlXXX.infinityfree.com';
const DB_NAME = 'if0_00000000_playlists';
const DB_USER = 'if0_00000000';
const DB_PASS = 'database-password';

// Password for admin.php (moderation page). Pick a strong one.
const ADMIN_PASSWORD = 'change-me-admin-password';

// One-time key for migrate.php. Delete migrate.php after the import.
const MIGRATE_KEY = 'change-me-migrate-key';

// Set to false once the deployment is verified (hides PHP error details).
const RR_DEBUG = false;
