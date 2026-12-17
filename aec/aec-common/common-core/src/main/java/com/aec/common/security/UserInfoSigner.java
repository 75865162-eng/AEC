package com.aec.common.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 网关 → 下游服务 用户身份头（X-USERINFO）的 HMAC-SHA256 签名工具。
 *
 * <p>背景：历史实现中网关仅把序列化后的 UserInfo 经 URL 编码放进 X-USERINFO 头，
 * 下游 UserInfoFilter 无条件信任。一旦业务端口可达，攻击者可直接伪造该头冒充管理员。
 * 加固后由网关使用共享密钥对原始 userinfo JSON 签名，下游校验签名后才信任。</p>
 */
public final class UserInfoSigner {

    public static final String HEADER_USER_INFO = "X-USERINFO";
    public static final String HEADER_SIGN = "X-USERINFO-SIGN";

    private UserInfoSigner() {
    }

    /** 对原始（URL 解码后的）userinfo JSON 计算 HMAC-SHA256，返回 URL 安全的十六进制字符串。 */
    public static String sign(String payload, String secret) {
        if (payload == null || secret == null || secret.isEmpty()) {
            return "";
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("userinfo sign failed", e);
        }
    }

    /** 常量时间比较签名，避免时序侧信道。 */
    public static boolean verify(String payload, String sign, String secret) {
        if (payload == null || sign == null || sign.isEmpty() || secret == null || secret.isEmpty()) {
            return false;
        }
        String expect = sign(payload, secret);
        return MessageDigest.isEqual(expect.getBytes(StandardCharsets.UTF_8), sign.trim().getBytes(StandardCharsets.UTF_8));
    }

    /** 生成 32 字节随机密钥（十六进制，供配置/运维初始化使用）。 */
    public static String randomSecret() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
