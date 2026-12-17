package com.aec.admin.common.util;
import org.apache.shiro.crypto.RandomNumberGenerator;
import org.apache.shiro.crypto.SecureRandomNumberGenerator;
import org.apache.shiro.crypto.hash.SimpleHash;
import org.apache.shiro.util.ByteSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import lombok.Data;
 
/**
 * 密码哈希工具。
 *
 * <p>【2026-12-18 安全加固】历史实现为 MD5(account+salt, 2 轮)，极易被离线爆破；
 * 现统一为 BCrypt（自适应成本），并保留旧哈希校验能力用于平滑迁移：
 * 旧用户首次登录成功后自动把库中哈希升级为 BCrypt，无需强制改密。</p>
 */
@Data
public class PasswordHelper {

    /** 仅用于校验历史遗留哈希。 */
    private static String algorithmName = "md5";
    private static int hashIterations = 2;

    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder(10);
    private static final String BCRYPT_PREFIX = "$2";


   public static String initRoundomSalt() {
	   RandomNumberGenerator randomNumberGenerator = new SecureRandomNumberGenerator();
	   return randomNumberGenerator.nextBytes().toHex();
   }
   
    /** 生成新口令哈希：一律 BCrypt（salt 参数保留以兼容调用方签名，BCrypt 自带随机盐）。 */
    public static String encryptPassword(String account,String password,String salt) {
        return BCRYPT.encode(password == null ? "" : password);
    }

    /** 历史 MD5(account+salt, 2 轮) 哈希，仅用于校验旧口令。 */
    public static String encryptLegacy(String account, String password, String salt) {
        return new SimpleHash(
                algorithmName,
                password == null ? "" : password,
                ByteSource.Util.bytes(account + salt),
                hashIterations).toHex();
    }

    /** 校验口令：自动识别 BCrypt / 历史 MD5×2 两种存储形态。 */
    public static boolean matches(String account, String rawPassword, String salt, String stored) {
        if (stored == null || stored.isEmpty()) {
            return false;
        }
        if (stored.startsWith(BCRYPT_PREFIX)) {
            try {
                return BCRYPT.matches(rawPassword == null ? "" : rawPassword, stored);
            } catch (Exception e) {
                return false;
            }
        }
        String legacy = encryptLegacy(account, rawPassword, salt);
        return MessageDigest.isEqual(
                legacy.getBytes(StandardCharsets.UTF_8), stored.getBytes(StandardCharsets.UTF_8));
    }

    /** 判断库中哈希是否为 BCrypt（用于登录成功后静默升级）。 */
    public static boolean isBcrypt(String stored) {
        return stored != null && stored.startsWith(BCRYPT_PREFIX);
    }
}
