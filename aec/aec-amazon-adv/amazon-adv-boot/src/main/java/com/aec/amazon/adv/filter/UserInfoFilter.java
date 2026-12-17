package com.aec.amazon.adv.filter;

import java.io.IOException;
import java.nio.charset.Charset;

import cn.hutool.core.net.URLDecoder;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.alibaba.fastjson.JSON;
import com.aec.common.security.UserInfoSigner;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;


@Slf4j
@Order(1)
@Component
public class UserInfoFilter implements Filter {

    @Value("${security.userinfo.sign-secret:}")
    private String signSecret;

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) request;
        String userInfoJson = req.getHeader(UserInfoContext.HEADER_USER_INFO);
        try {
            if (StringUtils.isNotBlank(userInfoJson)) {
                String decoded = URLDecoder.decode(userInfoJson, Charset.forName("utf-8"));
                String sign = req.getHeader(UserInfoSigner.HEADER_SIGN);
                if (!UserInfoSigner.verify(decoded, sign, signSecret)) {
                    log.warn("拒绝未签名或签名错误的用户身份头: uri={} ip={}", req.getRequestURI(), req.getRemoteAddr());
                    HttpServletResponse resp = (HttpServletResponse) response;
                    resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                    resp.setContentType("application/json;charset=UTF-8");
                    resp.getWriter().write("{\"code\":401,\"msg\":\"未授权的用户身份信息\"}");
                    return;
                }
                UserInfo userInfo = JSON.parseObject(decoded, UserInfo.class);
                UserInfoContext.set(userInfo);
            }
            chain.doFilter(request, response);
            log.debug("获取登录人信息");
        } finally {
            UserInfoContext.remove();
        }
    }
}
