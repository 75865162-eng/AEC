package com.aec.util;

import java.util.regex.Pattern;

/**
 * 动态 SQL 片段安全校验工具。
 *
 * <p>用于 paralist / serchlist / serchstr 等必须拼接进 MyBatis {@code ${}} 的场景。
 * 这类片段是「列名 + 比较符 + 值」或聚合表达式（如 {@code sum(field) alias}），
 * 列名/表达式无法用 {@code #{}} 参数化，故用「字符白名单 + SQL 危险关键字黑名单」
 * 双重校验来阻止注入，同时保留前端既有的传参格式（中英文字段名、比较符、逗号分隔）。</p>
 *
 * <p>用法：Controller 在拿到前端原始片段后、转换/入 Map 之前调用
 * {@link #requireSafe(String)}；非法片段抛 {@link IllegalArgumentException}，由全局异常处理器转为参数错误。</p>
 */
public final class SqlSafetyUtil {

    private SqlSafetyUtil() {}

    /**
     * 允许的字符：中英文、数字、下划线、点、逗号、空白、比较符(&gt; &lt; =)、
     * 百分号、负号、括号、加减乘除、星号。
     * 说明：星号/斜杠仅用于算术（如 price*qty、a/b），通配符与注释形态由黑名单拦截。
     */
    private static final Pattern SAFE_CHARS = Pattern.compile(
            "^[a-zA-Z0-9_\\u4e00-\\u9fa5\\s.,><=%\\-()+*/]+$");

    /**
     * 禁止的 SQL 关键字与注入片段（不区分大小写）。
     * 注意：字母关键字一律用 \\b 单词边界包裹，避免误伤合法动态列名——
     * 例如 fromDate / createTime / selected / ordermonth 等字段曾因裸子串匹配被误判为注入。
     * 符号类（-- /* ; ' " `）与函数形态（sleep( 等）保持原样，不影响真实注入拦截。
     */
    private static final Pattern DANGEROUS = Pattern.compile(
            "(?i)(\\bunion\\b|\\bselect\\b|\\binsert\\b|\\bdelete\\b|\\bdrop\\b|\\btruncate\\b|\\balter\\b|\\bcreate\\b|"
                    + "\\binto\\b|\\bfrom\\b|\\bwhere\\b|\\bgroup\\s+by\\b|\\border\\s+by\\b|\\bhaving\\b|\\bexec\\b|\\bexecute\\b|"
                    + "\\bdeclare\\b|\\bcast\\b|\\bconvert\\b|\\binformation_schema\\b|\\bsleep\\s*\\(|\\bbenchmark\\s*\\(|"
                    + "\\bload_file\\b|\\boutfile\\b|\\bdumpfile\\b|\\bextractvalue\\b|\\bupdatexml\\b|\\bgrant\\b|\\brevoke\\b|"
                    + "--|/\\*|\\*/|;|'|\\\"|`|\\bor\\b)");

    /** 动态片段最大长度，防止超长构造。 */
    private static final int MAX_LENGTH = 2000;

    /**
     * 校验动态 SQL 片段，合法则原样返回，非法抛异常。
     *
     * @param fragment 前端传入的动态片段（原始格式）
     * @return 原片段（未做改写）
     * @throws IllegalArgumentException 含非法字符、危险关键字或超长
     */
    public static String requireSafe(String fragment) {
        if (fragment == null) {
            return null;
        }
        String s = fragment.trim();
        if (s.isEmpty()) {
            return s;
        }
        if (s.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("SQL 动态条件过长");
        }
        if (!SAFE_CHARS.matcher(s).matches()) {
            throw new IllegalArgumentException("SQL 动态条件包含非法字符");
        }
        if (DANGEROUS.matcher(s).find()) {
            throw new IllegalArgumentException("SQL 动态条件包含危险关键字");
        }
        return fragment;
    }
}
