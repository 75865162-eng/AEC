package com.aec.util;

import com.aec.common.user.UserInfo;

/**
 * 租户（groupid）访问权限校验工具。
 *
 * <p>多租户 SaaS 中，财务等模块的 groupid 语义为「公司/账套」。前端会把当前选中的账套 id
 * 作为参数传入，服务端必须校验该账套是否在当前登录用户的可见范围内，防止水平越权。</p>
 *
 * <p>规则（复用财务模块既有的 {@code user.getGroups()} 过滤语义）：</p>
 * <ul>
 *   <li>admin / manager 用户：放行（与网关鉴权一致）</li>
 *   <li>groups 为空：视为不受限（管理员/未配置数据范围），放行</li>
 *   <li>groups 非空：groupid 必须在 groups 内，否则拒绝</li>
 * </ul>
 */
public final class GroupAccessUtil {

    private GroupAccessUtil() {}

    /**
     * 校验当前用户是否有权访问指定 groupid。
     *
     * @param user    当前登录用户（来自 UserInfoContext）
     * @param groupid 请求访问的租户/账套 id
     * @throws IllegalArgumentException 用户无权限访问该租户
     */
    public static void requireGroupAccess(UserInfo user, String groupid) {
        if (user == null) {
            throw new IllegalArgumentException("未获取到登录用户信息");
        }
        if (groupid == null || groupid.isEmpty()) {
            throw new IllegalArgumentException("groupid 不能为空");
        }
        String userType = user.getUsertype();
        if ("admin".equals(userType) || "manager".equals(userType)) {
            return;
        }
        if (user.getGroups() == null || user.getGroups().isEmpty()) {
            // 未配置数据范围，沿用既有语义：不限制
            return;
        }
        if (!user.getGroups().contains(groupid)) {
            throw new IllegalArgumentException("无权访问该租户数据");
        }
    }
}
