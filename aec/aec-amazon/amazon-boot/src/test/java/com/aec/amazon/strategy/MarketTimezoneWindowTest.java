package com.aec.amazon.strategy;

import com.aec.amazon.strategy.engine.MarketTimezoneWindow;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** D5 市场时区窗口工具单测。 */
class MarketTimezoneWindowTest {

    private final MarketTimezoneWindow tool = new MarketTimezoneWindow();

    @Test
    void marketplaceTimezoneMapping() {
        assertEquals("America/Los_Angeles", tool.timezoneOf("ATVPDKIKX0DER")); // US
        assertEquals("Europe/Berlin", tool.timezoneOf("A1PA6795UKMFR9"));       // DE
        assertEquals("Asia/Tokyo", tool.timezoneOf("A1VC38T7YXB528"));          // JP
        assertEquals("UTC", tool.timezoneOf("UNKNOWN"));                        // 明确回退
        assertEquals("UTC", tool.timezoneOf(null));
    }

    @Test
    void windowIsMarketLocalNaturalDays() {
        // 2026-12-12 08:00 UTC = US洛杉矶 12-12 00:00（当日）
        Instant t = Instant.parse("2026-12-12T08:00:00Z");
        MarketTimezoneWindow.Window us = tool.window("ATVPDKIKX0DER", t, 7);
        assertEquals("America/Los_Angeles", us.timezone);
        assertEquals(LocalDate.of(2026, 12, 6), us.startInclusive);  // 今日-6
        assertEquals(LocalDate.of(2026, 12, 13), us.endExclusive);    // 今日+1
        assertTrue(us.contains(LocalDate.of(2026, 12, 12)));
        assertTrue(us.contains(LocalDate.of(2026, 12, 6)));
        assertFalse(us.contains(LocalDate.of(2026, 12, 5)));
    }

    @Test
    void sameInstantDifferentMarketDifferentWindow() {
        // 边界时刻：UTC 12-12 08:00，洛杉矶=12-12 00:00，东京=12-12 17:00（同日）
        Instant t = Instant.parse("2026-12-12T08:00:00Z");
        MarketTimezoneWindow.Window us = tool.window("ATVPDKIKX0DER", t, 7);
        MarketTimezoneWindow.Window jp = tool.window("A1VC38T7YXB528", t, 7);
        assertEquals("America/Los_Angeles", us.timezone);
        assertEquals("Asia/Tokyo", jp.timezone);
    }

    @Test
    void windowDaysParameter() {
        Instant t = Instant.parse("2026-12-12T12:00:00Z");
        assertEquals(LocalDate.of(2026, 12, 13), tool.window("A1PA6795UKMFR9", t, 30).endExclusive);
        assertEquals(LocalDate.of(2026, 11, 13), tool.window("A1PA6795UKMFR9", t, 30).startInclusive); // today(12-12) - 29 = 11-13
    }
}
