-- ローカルの MySQL 用：クライアント管理サーバが使う表をすべて作る（何度実行しても壊れない）
-- 班の MySQL にはすでに表があるので、そちらには実行しない。
-- 既存の games 表に足りない列を足すときは、add-game-room-info.sql を使う。

CREATE TABLE IF NOT EXISTS users (
    id            INT AUTO_INCREMENT PRIMARY KEY,
    username      VARCHAR(255) NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL
);

CREATE TABLE IF NOT EXISTS games (
    id         INT AUTO_INCREMENT PRIMARY KEY,
    played_at  DATETIME DEFAULT CURRENT_TIMESTAMP,
    room_code  TEXT NULL,
    game_count INT NULL
);

CREATE TABLE IF NOT EXISTS game_results (
    id          INT AUTO_INCREMENT PRIMARY KEY,
    game_id     INT NOT NULL,
    user_id     INT NOT NULL,
    finish_rank INT NOT NULL,
    role        VARCHAR(10) NULL,
    FOREIGN KEY (game_id) REFERENCES games (id),
    FOREIGN KEY (user_id) REFERENCES users (id)
);
