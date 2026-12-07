#!/bin/sh

(
    set -eu
    password=$(printf '%s' "$LIFELEDGER_USER_DB_PASSWORD" | sed "s/'/''/g")
    MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket --user=root <<SQL
SET SESSION sql_mode = 'NO_BACKSLASH_ESCAPES';
CREATE DATABASE IF NOT EXISTS user_db CHARACTER SET utf8mb4;
CREATE USER IF NOT EXISTS 'lifeledger_user'@'%' IDENTIFIED BY '$password';
GRANT ALL PRIVILEGES ON user_db.* TO 'lifeledger_user'@'%';
SQL
)
