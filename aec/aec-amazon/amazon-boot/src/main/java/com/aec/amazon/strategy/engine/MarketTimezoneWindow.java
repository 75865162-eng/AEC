package com.aec.amazon.strategy.engine;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

/**
 * D5 销量窗口市场时区工具（影子复算能力，无状态纯计算，可单测）。
 *
 * <p>冻结口径 D5：7/15/30 日销量窗口按 Amazon 市场时区计算（与官方销售报告一致），
 * 而非数据库服务器时区。生产现状 SQL 用 MySQL now()/DB 时区，存在数小时窗口边界偏移。</p>
 *
 * <p>本工具提供按 marketplace 时区计算"最近 N 日"窗口边界的能力，用于：
 * ① 影子复算（dryRun）与 DB 时区结果对比；② 后续数据管道改造的口径基准。
 * 本轮不改动现有销量加工 SQL（历史重算成本需单独评估），仅落地可验证的影子能力。</p>
 *
 * 时区映射依据 Amazon 官方各市场报告时区（US/CA=洛杉矶；EU 各国=当地；JP=东京；AU=悉尼等）。
 */
@Component
public class MarketTimezoneWindow {

    public static final String CALC_VERSION = "v1.0.0-d5-market-tz";

    private static final Map<String, String> MARKETPLACE_TZ = new HashMap<>();
    static {
        // 北美
        MARKETPLACE_TZ.put("ATVPDKIKX0DER", "America/Los_Angeles"); // US
        MARKETPLACE_TZ.put("A2EUQ1WTGCTBG2", "America/Los_Angeles"); // CA
        MARKETPLACE_TZ.put("A1AM78C64UM0Y8", "America/Mexico_City"); // MX
        // 欧洲
        MARKETPLACE_TZ.put("A1F83G8C2ARO7P", "Europe/London");       // UK
        MARKETPLACE_TZ.put("A1PA6795UKMFR9", "Europe/Berlin");       // DE
        MARKETPLACE_TZ.put("A13V1IB3VIYZZH", "Europe/Paris");        // FR
        MARKETPLACE_TZ.put("APJ6JRA9NG5V4", "Europe/Rome");          // IT
        MARKETPLACE_TZ.put("A1RKKUPIHCS9HS", "Europe/Madrid");       // ES
        // 亚太
        MARKETPLACE_TZ.put("A1VC38T7YXB528", "Asia/Tokyo");          // JP
        MARKETPLACE_TZ.put("A39IBJ37TRP1C6", "Australia/Sydney");    // AU
        MARKETPLACE_TZ.put("A1T4FNIQYVNFI5", "Asia/Singapore");      // SG
        // 未知市场回退到 UTC（明确标注，不臆造）
    }
    private static final String FALLBACK_TZ = "UTC";

    /** 返回指定市场时区ID；未知市场回退 UTC（明确标注，不臆造具体市场时区）。 */
    public String timezoneOf(String marketplaceId) {
        if (marketplaceId == null) return FALLBACK_TZ;
        return MARKETPLACE_TZ.getOrDefault(marketplaceId, FALLBACK_TZ);
    }

    /**
     * 最近 N 日窗口 [startInclusive, endExclusive)，按市场当地"自然日"计算。
     * endExclusive = 今日+1（含今日）；startInclusive = 今日-(N-1)。共 N 个自然日。
     */
    public Window window(String marketplaceId, Instant instant, int days) {
        ZoneId zone = ZoneId.of(timezoneOf(marketplaceId));
        LocalDate today = instant.atZone(zone).toLocalDate();
        LocalDate startInclusive = today.minusDays(days - 1L);
        LocalDate endExclusive = today.plusDays(1);
        return new Window(marketplaceId, zone.getId(), startInclusive, endExclusive, days);
    }

    public static class Window {
        public final String marketplaceId;
        public final String timezone;
        public final LocalDate startInclusive;
        public final LocalDate endExclusive;
        public final int days;

        Window(String marketplaceId, String timezone, LocalDate startInclusive, LocalDate endExclusive, int days) {
            this.marketplaceId = marketplaceId;
            this.timezone = timezone;
            this.startInclusive = startInclusive;
            this.endExclusive = endExclusive;
            this.days = days;
        }

        public boolean contains(LocalDate orderDate) {
            return orderDate != null && !orderDate.isBefore(startInclusive) && orderDate.isBefore(endExclusive);
        }

        @Override
        public String toString() {
            return "Window{" + marketplaceId + " " + timezone + " [" + startInclusive + ", " + endExclusive + ") days=" + days + "}";
        }
    }
}
