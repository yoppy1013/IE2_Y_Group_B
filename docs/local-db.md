# ローカルの MySQL でクライアント管理サーバを動かす

班の MySQL（VPN 必須）に入れないときや、DB の動きを手元で確かめたいときの手順です。
表は `src/main/resources/db/schema.sql`にあります。班の MySQL と同じ表（`01_create_tables.sql`）に、ルーム情報の列を足したものです。

## A. Docker を使う（簡単）
1. Docker Desktop を入れて起動します。
2. リポジトリの直下で `docker compose up -d`
   - 初回だけ、`schema.sql` が自動で実行されて表ができます。
3. クライアント管理サーバを、プロファイル `local` 付きで起動します。
   ```
   mvn spring-boot:run -Pclientmanagement "-Dspring-boot.run.arguments=--spring.profiles.active=local"
   ```
   - IntelliJ の実行構成なら、プログラム引数に `--spring.profiles.active=local` を入れるだけです。
   - `local` は `application-local.properties` で、接続先を `localhost:13306`（ユーザ `group_b`、パスワード `local-dev`）にします。
   - **`local` を付けなければ、これまでどおり班の MySQL に向きます。** 環境変数 `CM_DB_PASSWORD` も、URL の指定も、いりません。
4. 止めるとき：`docker compose down`（データも消すなら `docker compose down -v`）

## B. Docker を使わない（MySQL を直接入れる）
1. MySQL Community Server（MySQL Installer for Windows）を入れます。ポートは 3306 のままでよいです。
2. MySQL に root で入り、次を実行します。
   ```
   CREATE DATABASE db_group_b CHARACTER SET utf8mb4;
   CREATE USER 'group_b'@'localhost' IDENTIFIED BY 'local-dev';
   GRANT ALL ON db_group_b.* TO 'group_b'@'localhost';

   SOURCE src/main/resources/db/schema.sql;
   ```
3. 起動は A の 3 と同じです。ポートが 3306 なので、`--cm.db.url=jdbc:mysql://localhost:3306/db_group_b` も付けます。

## 確認
- 起動時に「DB に接続できません」で落ちなければ成功です。
- アカウントを作る → 1 ゲーム終わる → 戦績が残る、まで見るには、4 人で 1 ゲーム遊びます。
- 中身は `docker exec -it ie2-group-b-mysql mysql -ugroup_b -plocal-dev db_group_b` で見られます。
  `SELECT * FROM users;` / `SELECT * FROM game_results;`

## 注意
- ここに書いた `local-dev` は手元専用のパスワードです。班の MySQL のパスワードは、これまでどおり環境変数 `CM_DB_PASSWORD` で渡し、リポジトリに書きません。
- ローカルの DB に入れたデータは、班の DB には反映されません。
