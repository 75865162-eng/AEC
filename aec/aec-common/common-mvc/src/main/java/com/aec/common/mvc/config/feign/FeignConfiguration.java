package com.aec.common.mvc.config.feign;


import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

import com.alibaba.fastjson.JSONObject;
import com.aec.common.security.UserInfoSigner;
import com.aec.common.user.UserInfo;
import com.aec.common.user.UserInfoContext;

import cn.hutool.core.net.URLEncodeUtil;
import feign.RequestInterceptor;
import feign.RequestTemplate;
import io.seata.core.context.RootContext;
import io.seata.tm.api.GlobalTransactionContext;

import java.nio.charset.Charset;
@Configuration
public class FeignConfiguration implements RequestInterceptor {

    @Value("${security.userinfo.sign-secret:}")
    private String signSecret;

    @Override
    public void apply(RequestTemplate requestTemplate) {
        requestTemplate.header(RootContext.KEY_XID.toLowerCase(), GlobalTransactionContext.getCurrentOrCreate().getXid());
        UserInfo user = UserInfoContext.get();
        if (user == null) {
            return;
        }
        String raw = JSONObject.toJSONString(user);
        String jsonuser = URLEncodeUtil.encode(raw, Charset.forName("utf-8"));
        requestTemplate.header(UserInfoContext.HEADER_USER_INFO, jsonuser);
        String sign = UserInfoSigner.sign(raw, signSecret);
        if (!sign.isEmpty()) {
            requestTemplate.header(UserInfoSigner.HEADER_SIGN, sign);
        }
    }
}
