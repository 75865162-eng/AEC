package com.aec.ai.persistence;

import com.aec.ai.chat.Billing.PointsLedger;
import com.aec.ai.chat.ConversationRepository;
import com.aec.ai.research.LiliTransport.HttpFetcher;
import com.aec.ai.skill.LlmClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 真实 IO 自动装配：仅当 {@code ai.persistence=jdbc} 时生效。
 * 默认（memory）不加载此类，AEC AI 保持纯内存低内存启动，200 测试与冒烟不受影响。
 */
@Configuration
@ConditionalOnProperty(name = "ai.persistence", havingValue = "jdbc")
public class JdbcAutoConfiguration {

    @Bean
    public DataSource aiDataSource(Environment env) {
        String url = env.getProperty("ai.datasource.url", "jdbc:mysql://127.0.0.1:13306/db_ai?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai");
        String user = env.getProperty("ai.datasource.username", "root");
        String pass = env.getProperty("ai.datasource.password", "");
        String driver = env.getProperty("ai.datasource.driver", "com.mysql.cj.jdbc.Driver");
        return DataSourceBuilder.create().url(url).username(user).password(pass).driverClassName(driver).build();
    }

    @Bean
    public JdbcTemplate aiJdbcTemplate(DataSource aiDataSource) {
        return new JdbcTemplate(aiDataSource);
    }

    /**
     * P0 数据底座：业务库【只读】连接，独立于 db_ai。
     * 仅当 ai.datasource.biz.enabled=true 时装配；必须用专用只读账号（GRANT SELECT）。
     * 供 StoreDataTools 的 data_* 三件套使用，与 AI 持久化库物理隔离。
     */
    @Bean("bizDataSource")
    @ConditionalOnProperty(name = "ai.datasource.biz.enabled", havingValue = "true")
    public DataSource bizDataSource(Environment env) {
        String url = env.getProperty("ai.datasource.biz.url", "");
        String user = env.getProperty("ai.datasource.biz.username", "");
        String pass = env.getProperty("ai.datasource.biz.password", "");
        String driver = env.getProperty("ai.datasource.biz.driver", "com.mysql.cj.jdbc.Driver");
        if (url == null || url.isEmpty()) {
            throw new IllegalStateException("ai.datasource.biz.enabled=true but url is empty");
        }
        return DataSourceBuilder.create().url(url).username(user).password(pass).driverClassName(driver).build();
    }

    @Bean("bizJdbcTemplate")
    @ConditionalOnProperty(name = "ai.datasource.biz.enabled", havingValue = "true")
    public JdbcTemplate bizJdbcTemplate(@Qualifier("bizDataSource") DataSource bizDataSource) {
        JdbcTemplate t = new JdbcTemplate(bizDataSource);
        t.setQueryTimeout(15); // 单查询 15 秒超时，防止慢查询拖垮生产库
        return t;
    }

    @Bean
    public ConversationRepository jdbcConversationRepository(JdbcTemplate aiJdbcTemplate) {
        return new JdbcConversationRepository(aiJdbcTemplate);
    }

    @Bean
    public com.aec.ai.research.ResearchStore jdbcResearchStore(JdbcTemplate aiJdbcTemplate) {
        return new JdbcResearchStore(aiJdbcTemplate);
    }

    @Bean
    public PointsLedger jdbcPointsLedger(JdbcTemplate aiJdbcTemplate, Environment env) {
        String org = env.getProperty("ai.points.defaultOrg", "system");
        String user = env.getProperty("ai.points.defaultUser", "system");
        return new JdbcPointsLedger(aiJdbcTemplate, org, user);
    }

    @Bean
    public LlmClient httpLlmClient(Environment env) {
        long timeoutMs = Long.parseLong(env.getProperty("ai.llm.timeoutMs", "60000"));
        // ToGo API 要求的固定请求头；可通过环境变量覆盖为空或其它值。
        String actorAuthorization = env.getProperty("ai.llm.actorAuthorization", "local-image-extension");
        return new HttpLlmClient(Duration.ofMillis(timeoutMs), actorAuthorization);
    }

    /** AI 模型配置持久化存储（apiKey/endpoint/model），供前端配置窗口与 probe/chat 读取。 */
    @Bean
    public JdbcModelSettingsStore jdbcModelSettingsStore(JdbcTemplate aiJdbcTemplate, Environment env) {
        return new JdbcModelSettingsStore(aiJdbcTemplate, env);
    }

    /** 市场数据源 MCP 配置存储（卖家精灵 / 西柚）。 */
    @Bean
    public MarketMcpSettingsStore marketMcpSettingsStore(JdbcTemplate aiJdbcTemplate) {
        return new MarketMcpSettingsStore(aiJdbcTemplate);
    }

    /** MCP 调用方 API Key 存储（页面生成/吊销；鉴权动态读取）。 */
    @Bean
    public McpApiKeyStore mcpApiKeyStore(JdbcTemplate aiJdbcTemplate) {
        return new McpApiKeyStore(aiJdbcTemplate);
    }

    /** 市场数据源 MCP 真实调用服务（test / tools / call）。 */
    @Bean
    public MarketMcpService marketMcpService(MarketMcpSettingsStore marketMcpSettingsStore) {
        return new MarketMcpService(marketMcpSettingsStore);
    }

    @Bean
    public HttpFetcher jdkHttpFetcher(Environment env) {
        String hosts = env.getProperty("ai.http.allowedHosts", "");
        Set<String> set = new HashSet<>();
        if (!hosts.isEmpty()) set.addAll(Arrays.asList(hosts.split(",")));
        long timeoutMs = Long.parseLong(env.getProperty("ai.http.timeoutMs", "30000"));
        int maxBytes = Integer.parseInt(env.getProperty("ai.http.maxBodyBytes", "8000000"));
        return new JdkHttpFetcher(Duration.ofMillis(timeoutMs), maxBytes, set);
    }
}
