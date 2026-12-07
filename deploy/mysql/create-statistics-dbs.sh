#!/bin/sh

(
    set -eu
    analysis_password=$(printf '%s' "$LIFELEDGER_ANALYSIS_DB_PASSWORD" | sed "s/'/''/g")
    notification_password=$(printf '%s' "$LIFELEDGER_NOTIFICATION_DB_PASSWORD" | sed "s/'/''/g")
    MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket --user=root <<SQL
SET SESSION sql_mode = 'NO_BACKSLASH_ESCAPES';
CREATE DATABASE IF NOT EXISTS analysis_db CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'lifeledger_analysis'@'%' IDENTIFIED BY '$analysis_password';
GRANT ALL PRIVILEGES ON analysis_db.* TO 'lifeledger_analysis'@'%';
CREATE DATABASE IF NOT EXISTS notification_db CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'lifeledger_notification'@'%' IDENTIFIED BY '$notification_password';
GRANT ALL PRIVILEGES ON notification_db.* TO 'lifeledger_notification'@'%';
SQL
)
