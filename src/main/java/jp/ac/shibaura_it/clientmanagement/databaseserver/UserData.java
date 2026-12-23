package jp.ac.shibaura_it.clientmanagement.databaseserver;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * アカウント1件（DB のユーザ表の1行）。
 * UC001 の saveAccount で保存し、UC002 の findAccount で照合に使う。
 */
public class UserData {

    /** ユーザ名（ログインID） */
    private final String userId;

    /** パスワード */
    private final String userPassword;

    private final String passwordSalt;

    public UserData(String userId, String userPassword) {
        this.userId = userId;
        this.userPassword = userPassword;
        this.passwordSalt = null;
    }

    public UserData(String userId, String passwordHash, String passwordSalt, boolean hashed) {
        this.userId = userId;
        this.userPassword = hashed ? passwordHash : passwordHash;
        this.passwordSalt = hashed ? passwordSalt : null;
    }

    public String getUserId() {
        return userId;
    }

    public String getUserPassword() {
        return userPassword;
    }

    /** @return password がこのアカウントのパスワードと一致すれば true（UC002 の照合） */
    public boolean matchesPassword(String password) {
        if (password == null || userPassword == null) {
            return false;
        }
        if (passwordSalt == null) {
            return userPassword.equals(password);
        }
        return constantTimeEquals(userPassword, hashPassword(password, passwordSalt));
    }

    /** DB の users.password_hash に入れる形式の先頭（"sha256$ソルト$ハッシュ"） */
    private static final String STORED_PREFIX = "sha256$";

    /**
     * DB の users.password_hash に保存する文字列を返す（"sha256$ソルト(16進)$ハッシュ(16進)"）。
     *
     * @throws IllegalStateException ハッシュ化していないアカウントのとき
     */
    public String toStoredHash() {
        if (passwordSalt == null) {
            throw new IllegalStateException("ハッシュ化していないパスワードは保存できません");
        }
        return STORED_PREFIX + passwordSalt + "$" + userPassword;
    }

    /**
     * DB の users.password_hash から作る。形式が正しくなければ、どのパスワードとも一致しないアカウントにする。
     */
    public static UserData fromStoredHash(String userId, String storedHash) {
        if (storedHash != null && storedHash.startsWith(STORED_PREFIX)) {
            String[] parts = storedHash.substring(STORED_PREFIX.length()).split("\\$", -1);
            if (parts.length == 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
                try {
                    HexFormat.of().parseHex(parts[0]);
                    return new UserData(userId, parts[1], parts[0], true);
                } catch (IllegalArgumentException e) {
                    // 16進でないソルトは正しくない形式として扱う
                }
            }
        }
        return new UserData(userId, null);
    }

    public static UserData createHashed(String userId, String password) {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        String salt = HexFormat.of().formatHex(bytes);
        return new UserData(userId, hashPassword(password, salt), salt, true);
    }

    private static String hashPassword(String password, String salt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(HexFormat.of().parseHex(salt));
            return HexFormat.of().formatHex(digest.digest(password.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null || expected.length() != actual.length()) {
            return false;
        }
        int mismatch = 0;
        for (int i = 0; i < expected.length(); i++) {
            mismatch |= expected.charAt(i) ^ actual.charAt(i);
        }
        return mismatch == 0;
    }

    @Override
    public String toString() {
        // パスワードはログに出さない
        return "UserData{userId=" + userId + "}";
    }
}
