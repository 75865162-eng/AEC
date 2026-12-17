package com.aec.common.mvc.filter;

import java.io.IOException;
import java.io.UnsupportedEncodingException;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.alibaba.fastjson.JSON;
import com.aec.common.security.UserInfoSigner;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;

import cn.hutool.core.util.StrUtil;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;


@Slf4j
@Order(1)
@Component
public class UserInfoFilter implements Filter {

    /** 网关与下游共享的签名密钥；未配置时拒绝一切带 X-USERINFO 的请求（fail-closed）。 */
    @Value("${security.userinfo.sign-secret:}")
    private String signSecret;

    public static String getHeader(HttpServletRequest request, String name)
    {
        String value = request.getHeader(name);
        if (StrUtil.isEmpty(value))
        {
            return "";
        }
        try {
            return java.net.URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return "";
        }
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        String userInfoJson = getHeader(req, UserInfoContext.HEADER_USER_INFO);
        try {
            if (StrUtil.isNotBlank(userInfoJson)) {
                String sign = req.getHeader(UserInfoSigner.HEADER_SIGN);
                if (!UserInfoSigner.verify(userInfoJson, sign, signSecret)) {
                    log.warn("拒绝未签名或签名错误的用户身份头: uri={} ip={}", req.getRequestURI(), req.getRemoteAddr());
                    writeUnauthorized((HttpServletResponse) response);
                    return;
                }
                UserInfo userInfo = JSON.parseObject(userInfoJson, UserInfo.class);
                UserInfoContext.set(userInfo);
            }
            chain.doFilter(request, response);
            log.debug("获取登录人信息");
        } finally {
            UserInfoContext.remove();
        }
    }

    private void writeUnauthorized(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"code\":401,\"msg\":\"未授权的用户身份信息\"}");
    }
}
