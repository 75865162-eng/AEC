package com.aec.amazon.dq;

import com.aec.amazon.dq.service.impl.DqServiceImpl;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P0-7b 链路派生日期转换单测：JDBC 驱动可能返回 Date/LocalDateTime/未知类型，
 * toDate 必须兼容并绝不抛 ClassCastException（生产曾因强转 LocalDateTime 报 400）。
 */
public class DqServiceDateTest {

    private Date callToDate(Object o) throws Exception {
        Method m = DqServiceImpl.class.getDeclaredMethod("toDate", Object.class);
        m.setAccessible(true);
        return (Date) m.invoke(null, o);
    }

    @Test
    public void javaUtilDatePassThrough() throws Exception {
        Date d = new Date(1700000000000L);
        assertSame(d, callToDate(d));
    }

    @Test
    public void localDateTimeConverted() throws Exception {
        LocalDateTime ldt = LocalDateTime.of(2026, 12, 13, 4, 25, 0);
        Date d = callToDate(ldt);
        assertNotNull(d);
        assertEquals(ldt.atZone(ZoneId.systemDefault()).toInstant(), d.toInstant());
    }

    @Test
    public void nullAndUnknownReturnNull() throws Exception {
        assertNull(callToDate(null));
        assertNull(callToDate("not-a-date"));
        assertNull(callToDate(12345));
    }
}
