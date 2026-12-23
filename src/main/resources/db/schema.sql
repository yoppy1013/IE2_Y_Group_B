-- ローカルの MySQL 用：班の MySQL（01_create_tables.sql）と同じ表を作り、
-- ルーム情報の列（add-game-room-info.sql と同じ内容）まで足す。
-- 班の MySQL にはすでに表があるので、そちらには実行しない。

USE db_group_b;

CREATE TABLE IF NOT EXISTS users (
    id            INT          NOT NULL AUTO_INCREMENT COMMENT 'ユーザID',
    username      VARCHAR(20)  NOT NULL COMMENT 'ユーザ名（表示名を兼ねる）',
    password_hash VARCHAR(255) NOT NULL COMMENT 'ハッシュ化したパスワード',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '登録日時',
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_username (username),
    CONSTRAINT chk_users_username CHECK (username REGEXP '^[0-9A-Za-z]{1,20}$')
) COMMENT = 'ユーザ情報';

CREATE TABLE IF NOT EXISTS games (
    id        INT      NOT NULL AUTO_INCREMENT COMMENT '対戦ID',
    played_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '対戦日時',
    PRIMARY KEY (id)
) COMMENT = '対戦';

CREATE TABLE IF NOT EXISTS game_results (
    id          INT NOT NULL AUTO_INCREMENT COMMENT '対戦結果ID',
    game_id     INT NOT NULL COMMENT '対戦ID',
    user_id     INT NOT NULL COMMENT 'ユーザID',
    finish_rank INT NOT NULL COMMENT '順位（1から4）',
    title       VARCHAR(4) GENERATED ALWAYS AS (
                    CASE finish_rank
                        WHEN 1 THEN '大富豪'
                        WHEN 2 THEN '富豪'
                        WHEN 3 THEN '貧民'
                        WHEN 4 THEN '大貧民'
                    END
                ) STORED COMMENT '身分（順位から自動で決まる）',
    role        ENUM('A', 'B', 'C', 'D') NOT NULL COMMENT '役職',
    PRIMARY KEY (id),
    UNIQUE KEY uq_results_game_user (game_id, user_id),
    UNIQUE KEY uq_results_game_rank (game_id, finish_rank),
    UNIQUE KEY uq_results_game_role (game_id, role),
    CONSTRAINT chk_results_rank CHECK (finish_rank BETWEEN 1 AND 4),
    CONSTRAINT fk_results_game FOREIGN KEY (game_id) REFERENCES games (id),
    CONSTRAINT fk_results_user FOREIGN KEY (user_id) REFERENCES users (id)
) COMMENT = '対戦結果';

-- ルーム情報（add-game-room-info.sql と同じ。新しく作る表なので、ここで一緒に足す）
ALTER TABLE games
    ADD COLUMN room_code TEXT NULL,
    ADD COLUMN game_count INT NULL;
