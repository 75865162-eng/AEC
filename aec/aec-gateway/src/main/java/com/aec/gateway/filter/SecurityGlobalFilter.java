package com.aec.gateway.filter;



import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.aec.common.CacheConstants;
import com.aec.common.security.UserInfoSigner;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.util.PathMatcher;
import org.springframework.web.server.ServerWebExchange;

import com.alibaba.fastjson.JSONObject;
import com.aec.common.result.ResultCode;
import com.aec.common.user.UserInfo;
import com.aec.gateway.utils.ResponseUtils;

import cn.hutool.core.collection.CollectionUtil;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import reactor.core.publisher.Mono;
@ConfigurationProperties(prefix = "security")
@Component
@RequiredArgsConstructor
public class SecurityGlobalFilter implements GlobalFilter, Ordered {

	@Setter
	private List<String> ignoreUrls;
	private final Map<String, Boolean> whiteList = new ConcurrentHashMap<String, Boolean>();
	private final Map<String, Boolean> authList = new ConcurrentHashMap<String, Boolean>();
	/** 缓存上限，防止攻击者用随机路径打爆堆内存。 */
	private static final int MAX_CACHE_SIZE = 2000;
	/** Swagger/OpenAPI 路径（仅在显式开启 security.swagger-docs-enabled=true 时放行，生产默认关闭）。 */
	private static final Pattern SWAGGER_PATH = Pattern.compile(
			"(?i)^(?:/[a-z0-9_-]+)?/(?:v2/api-docs|v3/api-docs|swagger-ui|swagger-resources|doc\\.html|webjars)(?:/.*)?$");
    public static final String HEADER_USER_INFO = "X-USERINFO";
    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Value("${security.swagger-docs-enabled:false}")
    private boolean swaggerDocsEnabled;

    @Value("${security.userinfo.sign-secret:}")
    private String signSecret;

    
    boolean filterIsIgnoreUrl(String path) {
    	    if (swaggerDocsEnabled && SWAGGER_PATH.matcher(path).matches()) return true;
    	    if (whiteList.containsKey(path)) return true;
    	    if (authList.containsKey(path)) return false;
    	    boolean ignore=false;
    	    if (ignoreUrls != null) {
    	        AntPathMatcher antPathMatcher = new AntPathMatcher();
    	        for(String pattern:ignoreUrls) {
	         	  ignore=antPathMatcher.match(pattern, path);
	         	  if(ignore) {
	         		  break;
	         	  }
	            }
    	    }
    	    if (whiteList.size() >= MAX_CACHE_SIZE) whiteList.clear();
    	    if (authList.size() >= MAX_CACHE_SIZE) authList.clear();
    	    if(ignore) {
    	    	whiteList.put(path, Boolean.TRUE);
    	    }else {
    	    	authList.put(path, Boolean.TRUE);
    	    }
    	    return ignore;
    }
    
 
    public Boolean checkAuthority(ServerWebExchange exchange,UserInfo user) {
        ServerHttpRequest request = exchange.getRequest();
        if (request.getMethod() == HttpMethod.OPTIONS) { // 预检请求放行
            return true;
        }
        boolean isadmin="admin".equals(user.getUsertype());
        boolean ismanager="manager".equals(user.getUsertype());
        if(isadmin||ismanager) {
        	return true;
        }
        PathMatcher pathMatcher = new AntPathMatcher();
        //String method = request.getMethod().name();
        String path = request.getURI().getPath();
        String method = request.getMethod().name();
        String restfulPath = method + ":" + path;
        /**
         * 鉴权开始
         *
         * 缓存取 [URL权限-角色集合] 规则数据
         * urlPermRolesRules = [{'key':'GET:/api/v1/users/*','value':['ADMIN','TEST']},...]
         */
        Map<Object, Object> urlPermRolesRules = stringRedisTemplate.opsForHash().entries("system:perm_roles_rule:url:");
        // 根据请求路径判断有访问权限的角色列表
        List<String> authorizedRoles = new ArrayList<>(); // 拥有访问权限的角色
        boolean requireCheck = false; // 是否需要鉴权，默认未设置拦截规则不需鉴权

        for (Entry<Object, Object> permRoles : urlPermRolesRules.entrySet()) {
            String perm = permRoles.getKey().toString();
            if (pathMatcher.match(perm, restfulPath)) {
	        	 if (requireCheck == false) {
	                 requireCheck = true;
	             }
            	if(permRoles.getValue()!=null) {
            		 String roles = permRoles.getValue().toString();
            		 if(roles!=null) {
            			 String[] rolesArray=roles.split(",");
            			 if(rolesArray!=null&&rolesArray.length>0) {
            				 authorizedRoles.addAll(Arrays.asList(rolesArray));
            			 }
                		
            		 }
            		 
            	}
            }
        }
        if (requireCheck == false) {
            return true;
        }

        List<String> list =user.getRoles();
        boolean hasAuthorized =false;
        if (list != null) {
            for(String roleCode:list) {
                  hasAuthorized =hasAuthorized|| CollectionUtil.isNotEmpty(authorizedRoles) && authorizedRoles.contains(roleCode);
            }
        }
        return hasAuthorized;
    }

    /** 构造一个已移除客户端伪造身份头（X-USERINFO / X-USERINFO-SIGN）的 exchange。 */
    private ServerWebExchange stripIdentityHeaders(ServerWebExchange exchange) {
        ServerHttpRequest clean = exchange.getRequest().mutate()
                .headers(h -> {
                    h.remove(HEADER_USER_INFO);
                    h.remove(UserInfoSigner.HEADER_SIGN);
                })
                .build();
        return exchange.mutate().request(clean).build();
    }
    
    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
          // 无论是否白名单，先剥离外部传入的身份头，杜绝伪造。
          exchange = stripIdentityHeaders(exchange);
          String token = exchange.getRequest().getHeaders().getFirst("jsessionid");
          URI uri = exchange.getRequest().getURI();
          String path=uri.getPath();
          if(filterIsIgnoreUrl(path)) {
        	   return chain.filter(exchange);  
          }
          boolean flag =false;

            if(token!=null) {
            	flag=stringRedisTemplate.hasKey(CacheConstants.LOGIN_TOKEN_KEY+token);
            }
            if (!flag) {
              	 ServerHttpResponse response = exchange.getResponse();
                return ResponseUtils.writeErrorInfo(response, ResultCode.TOKEN_ACCESS_FORBIDDEN);
            }
            String user = stringRedisTemplate.opsForValue().get(CacheConstants.LOGIN_TOKEN_KEY+token);
            if (user == null) {
                ServerHttpResponse response = exchange.getResponse();
                return ResponseUtils.writeErrorInfo(response, ResultCode.TOKEN_ACCESS_FORBIDDEN);
            }
            stringRedisTemplate.expire(CacheConstants.LOGIN_TOKEN_KEY+token,3,java.util.concurrent.TimeUnit.HOURS);
            JSONObject jsonObject=JSONObject.parseObject(user);
            UserInfo stu=(UserInfo)JSONObject.toJavaObject(jsonObject, UserInfo.class);
            if(stu.getSession().equals(token)) {
            	if(checkAuthority(exchange,stu)) {
                    ServerHttpRequest.Builder mutate =  exchange.getRequest().mutate();
                    addHeader( mutate, HEADER_USER_INFO, user);
                    String sign = UserInfoSigner.sign(user, signSecret);
                    if (!sign.isEmpty()) {
                        mutate.header(UserInfoSigner.HEADER_SIGN, sign);
                    }
                    ServerHttpRequest request = mutate.build();
                    exchange = exchange.mutate().request(request).build();
            	}else {
            		 ServerHttpResponse response = exchange.getResponse();
                     return ResponseUtils.writeErrorInfo(response, ResultCode.ACCESS_UNAUTHORIZED);
            	}
            
            }else {
            	 ServerHttpResponse response = exchange.getResponse();
                 return ResponseUtils.writeErrorInfo(response, ResultCode.TOKEN_ACCESS_FORBIDDEN);
            }
        return chain.filter(exchange);
    }

    private void addHeader(ServerHttpRequest.Builder mutate, String name, Object value)
    {
        if (value == null)
        {
            return;
        }
        String valueStr = value.toString();
        String valueEncode = null;
        try {
            valueEncode = URLEncoder.encode(valueStr, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new RuntimeException(e);
        }
        mutate.header(name, valueEncode);
    }
    @Override
    public int getOrder() {
        return 0;
    }
}
