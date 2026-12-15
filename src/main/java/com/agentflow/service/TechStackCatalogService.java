package com.agentflow.service;

import com.agentflow.config.AgentFlowProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 技术栈目录：供「新建项目 → 技术栈约束」多选下拉使用。
 *
 * <p>打开下拉时调用 {@link #catalog(String)}：返回「内置精选主流技术栈/框架」+「联网查询到的当前热门框架」的合并列表。
 * 在线数据源为 GitHub 仓库搜索 API（topic:framework 按 star 热度排序）；结果有缓存，失败时静默回退到内置列表。</p>
 */
@Service
public class TechStackCatalogService {

    private static final Logger log = LoggerFactory.getLogger(TechStackCatalogService.class);

    /** 单条技术栈选项；source: builtin（内置精选） / github（在线查询到的热门框架） */
    public record Option(String name, String category, String description, String language, Integer stars, String source) {
    }

    public record Catalog(List<Option> items, boolean remoteUsed, Instant fetchedAt) {
    }

    private final AgentFlowProperties properties;
    private final RestClient restClient;
    private final List<Option> builtin = builtinOptions();

    private volatile List<Option> remoteCache = List.of();
    private volatile Instant remoteFetchedAt;
    private volatile boolean remoteOk = false;
    private volatile Instant lastAttemptAt;

    public TechStackCatalogService(AgentFlowProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutMs = Math.max(1, properties.getCatalog().getTimeoutSeconds()) * 1000;
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    /**
     * 应用启动后后台预热一次在线目录缓存，避免用户第一次展开下拉时等待联网查询。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        Thread thread = new Thread(this::refreshRemoteIfNeeded, "catalog-warmup");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * 返回目录（可按关键字模糊过滤）；query 为空时返回全部。
     */
    public Catalog catalog(String query) {
        refreshRemoteIfNeeded();

        Map<String, Option> seen = new LinkedHashMap<>();
        List<Option> all = new ArrayList<>();
        for (Option option : builtin) {
            seen.put(normalizeKey(option.name()), option);
            all.add(option);
        }
        for (Option option : remoteCache) {
            if (seen.putIfAbsent(normalizeKey(option.name()), option) == null) {
                all.add(option);
            }
        }
        if (query != null && !query.isBlank()) {
            all = filterAndRank(all, query);
        }
        return new Catalog(all, remoteOk && !remoteCache.isEmpty(), remoteFetchedAt);
    }

    // ------------------------------------------------------------------ 在线查询

    private void refreshRemoteIfNeeded() {
        AgentFlowProperties.CatalogProps cfg = properties.getCatalog();
        if (!cfg.isRemoteEnabled()) {
            return;
        }
        Instant now = Instant.now();
        if (remoteFetchedAt != null && Duration.between(remoteFetchedAt, now).toMinutes() < cfg.getCacheMinutes()) {
            return;
        }
        if (lastAttemptAt != null && Duration.between(lastAttemptAt, now).toMinutes() < cfg.getRetryMinutes()) {
            return;
        }
        synchronized (this) {
            Instant current = Instant.now();
            if (lastAttemptAt != null && Duration.between(lastAttemptAt, current).toMinutes() < cfg.getRetryMinutes()) {
                return;
            }
            lastAttemptAt = current;
            try {
                List<Option> fetched = fetchRemote(cfg);
                remoteCache = fetched;
                remoteFetchedAt = Instant.now();
                remoteOk = true;
                log.info("在线技术栈目录已更新：{} 项（GitHub 热门框架）", fetched.size());
            } catch (Exception e) {
                remoteOk = false;
                log.warn("在线查询技术栈目录失败，本次使用内置列表: {}", e.getMessage());
            }
        }
    }

    private List<Option> fetchRemote(AgentFlowProperties.CatalogProps cfg) {
        JsonNode root = restClient.get()
                .uri(cfg.getRemoteUrl())
                .header(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .header(HttpHeaders.USER_AGENT, "AgentFlow")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .retrieve()
                .body(JsonNode.class);
        if (root == null || !root.path("items").isArray()) {
            throw new IllegalStateException("在线数据源返回格式异常");
        }
        List<Option> list = new ArrayList<>();
        for (JsonNode item : root.path("items")) {
            String name = item.path("name").asText("").trim();
            if (name.isEmpty()) {
                continue;
            }
            String desc = item.path("description").asText("");
            if (desc.length() > 90) {
                desc = desc.substring(0, 90) + "…";
            }
            String language = item.path("language").asText("");
            int stars = item.path("stargazers_count").asInt(0);
            list.add(new Option(name, "GitHub 热门框架", desc, language, stars, "github"));
        }
        return list;
    }

    // ------------------------------------------------------------------ 模糊匹配

    /** 按空白拆词，每个词都需命中（子串或按顺序的子序列），大小写不敏感（对任意文本的通用匹配，用于测试/工具） */
    public static boolean fuzzyMatch(String haystack, String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String h = haystack.toLowerCase(Locale.ROOT);
        for (String token : query.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            if (h.contains(token) || isSubsequence(h, token)) {
                continue;
            }
            return false;
        }
        return true;
    }

    /**
     * 选项过滤 + 相关度排序：
     * 每个词要么命中全文子串（名称/分类/描述/语言），要么命中「名称」的顺序子序列（容忍拼写缩写，如 sprng → spring）；
     * 排序：名称包含 > 全文包含 > 名称子序列，同档保持原顺序。
     */
    private static List<Option> filterAndRank(List<Option> options, String query) {
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        for (String t : q.split("\\s+")) {
            if (!t.isEmpty()) {
                tokens.add(t);
            }
        }
        record Scored(Option option, int score, int index) {
        }
        List<Scored> scored = new ArrayList<>();
        for (int i = 0; i < options.size(); i++) {
            Option o = options.get(i);
            String name = nullSafe(o.name()).toLowerCase(Locale.ROOT);
            String hay = haystack(o).toLowerCase(Locale.ROOT);
            boolean hit = tokens.stream().allMatch(t -> hay.contains(t) || isSubsequence(name, t));
            if (!hit) {
                continue;
            }
            int score = name.contains(q) ? 0 : (hay.contains(q) ? 1 : 2);
            scored.add(new Scored(o, score, i));
        }
        scored.sort((a, b) -> a.score() != b.score()
                ? Integer.compare(a.score(), b.score())
                : Integer.compare(a.index(), b.index()));
        List<Option> result = new ArrayList<>(scored.size());
        for (Scored s : scored) {
            result.add(s.option());
        }
        return result;
    }

    private static boolean isSubsequence(String haystack, String token) {
        int i = 0;
        for (int k = 0; k < haystack.length() && i < token.length(); k++) {
            if (haystack.charAt(k) == token.charAt(i)) {
                i++;
            }
        }
        return i == token.length();
    }

    private static String haystack(Option o) {
        return o.name() + " " + nullSafe(o.category()) + " " + nullSafe(o.description()) + " "
                + nullSafe(o.language()) + " " + nullSafe(o.source());
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    /** 归一化用于去重：只保留小写字母（"Spring Boot 3" 与 "spring-boot" 视为同一项） */
    private static String normalizeKey(String name) {
        if (name == null) {
            return "";
        }
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }

    // ------------------------------------------------------------------ 内置精选列表

    private static Option opt(String name, String category, String description) {
        return new Option(name, category, description, null, null, "builtin");
    }

    private static List<Option> builtinOptions() {
        List<Option> list = new ArrayList<>();
        // 语言 / 运行时
        list.add(opt("Java 17", "语言/运行时", "LTS 版本，企业后端主流"));
        list.add(opt("Java 21", "语言/运行时", "最新 LTS，虚拟线程等新特性"));
        list.add(opt("Kotlin", "语言/运行时", "JVM 上的现代语言，可与 Java 混用"));
        list.add(opt("Go", "语言/运行时", "高并发、部署简单的云原生语言"));
        list.add(opt("Python 3.12", "语言/运行时", "快速开发、AI/数据场景常用"));
        list.add(opt("Node.js 22", "语言/运行时", "JavaScript/TypeScript 服务端运行时"));
        list.add(opt(".NET 8", "语言/运行时", "微软跨平台企业级开发平台"));
        list.add(opt("Rust", "语言/运行时", "内存安全、高性能的系统编程语言"));
        // 后端框架
        list.add(opt("Spring Boot 3", "后端框架", "Java 生态事实标准微服务框架"));
        list.add(opt("Spring Cloud", "后端框架", "微服务治理全家桶（注册发现/配置/网关）"));
        list.add(opt("Spring Cloud Alibaba", "后端框架", "阿里微服务体系（Nacos/Sentinel/Seata）"));
        list.add(opt("Quarkus", "后端框架", "云原生 Java 框架，启动快、内存低"));
        list.add(opt("Micronaut", "后端框架", "编译期 DI 的轻量 JVM 框架"));
        list.add(opt("NestJS", "后端框架", "Node.js 渐进式企业级框架"));
        list.add(opt("Express", "后端框架", "Node.js 轻量 Web 框架"));
        list.add(opt("Fastify", "后端框架", "高性能 Node.js Web 框架"));
        list.add(opt("FastAPI", "后端框架", "Python 现代异步 Web 框架"));
        list.add(opt("Django", "后端框架", "Python 全家桶 Web 框架"));
        list.add(opt("Flask", "后端框架", "Python 轻量 Web 框架"));
        list.add(opt("Gin", "后端框架", "Go 高性能 Web 框架"));
        list.add(opt("Echo", "后端框架", "Go 轻量 Web 框架"));
        list.add(opt("Fiber", "后端框架", "Go 类 Express 风格 Web 框架"));
        list.add(opt("ASP.NET Core", "后端框架", "微软跨平台 Web 框架"));
        // 数据访问
        list.add(opt("Spring Data JPA", "数据访问", "JPA/Hibernate 抽象，Repository 风格"));
        list.add(opt("MyBatis-Plus", "数据访问", "MyBatis 增强，国内常用"));
        list.add(opt("MyBatis", "数据访问", "半自动 SQL 映射框架"));
        list.add(opt("jOOQ", "数据访问", "类型安全的 SQL DSL"));
        list.add(opt("Hibernate", "数据访问", "JPA 参考实现 / ORM"));
        list.add(opt("Prisma", "数据访问", "Node.js/TypeScript ORM"));
        list.add(opt("SQLAlchemy", "数据访问", "Python ORM / SQL 工具"));
        list.add(opt("GORM", "数据访问", "Go ORM 框架"));
        // 数据库
        list.add(opt("MySQL 8", "数据库", "最常用的开源关系型数据库"));
        list.add(opt("PostgreSQL 16", "数据库", "功能强大的开源关系型数据库"));
        list.add(opt("Oracle", "数据库", "企业级商用关系型数据库"));
        list.add(opt("SQL Server", "数据库", "微软关系型数据库"));
        list.add(opt("MariaDB", "数据库", "MySQL 分支，开源友好"));
        list.add(opt("SQLite", "数据库", "嵌入式轻量数据库"));
        list.add(opt("MongoDB", "数据库", "文档型 NoSQL 数据库"));
        list.add(opt("Elasticsearch", "数据库", "全文检索与日志分析引擎"));
        list.add(opt("ClickHouse", "数据库", "列式分析型数据库"));
        list.add(opt("TiDB", "数据库", "分布式 NewSQL（MySQL 兼容）"));
        list.add(opt("达梦 DM8", "数据库", "国产关系型数据库"));
        list.add(opt("openGauss", "数据库", "华为开源关系型数据库"));
        // 缓存 / 消息
        list.add(opt("Redis", "缓存/消息", "内存缓存与分布式锁"));
        list.add(opt("Kafka", "缓存/消息", "高吞吐分布式消息流平台"));
        list.add(opt("RabbitMQ", "缓存/消息", "AMQP 消息队列"));
        list.add(opt("RocketMQ", "缓存/消息", "阿里分布式消息中间件"));
        list.add(opt("Pulsar", "缓存/消息", "云原生消息流平台"));
        list.add(opt("NATS", "缓存/消息", "轻量高性能消息系统"));
        // 前端
        list.add(opt("React", "前端", "组件化前端 UI 库"));
        list.add(opt("Vue 3", "前端", "渐进式前端框架"));
        list.add(opt("Angular", "前端", "企业级前端框架"));
        list.add(opt("Next.js", "前端", "React 全栈框架"));
        list.add(opt("Nuxt", "前端", "Vue 全栈框架"));
        list.add(opt("Vite", "前端", "现代前端构建工具"));
        // 部署 / 运维
        list.add(opt("Docker", "部署/运维", "容器化打包与运行"));
        list.add(opt("Kubernetes", "部署/运维", "容器编排平台"));
        list.add(opt("Nginx", "部署/运维", "反向代理与负载均衡"));
        list.add(opt("Helm", "部署/运维", "Kubernetes 应用包管理"));
        list.add(opt("Prometheus", "部署/运维", "指标采集与监控"));
        list.add(opt("Grafana", "部署/运维", "可视化监控大盘"));
        list.add(opt("Jenkins", "部署/运维", "持续集成/持续交付"));
        list.add(opt("GitHub Actions", "部署/运维", "GitHub 原生 CI/CD"));
        // 测试
        list.add(opt("JUnit 5", "测试", "Java 单元测试框架"));
        list.add(opt("Mockito", "测试", "Java Mock 框架"));
        list.add(opt("Testcontainers", "测试", "基于容器的集成测试"));
        list.add(opt("Jest", "测试", "JavaScript 测试框架"));
        list.add(opt("Vitest", "测试", "Vite 生态单元测试框架"));
        list.add(opt("pytest", "测试", "Python 测试框架"));
        return List.copyOf(list);
    }
}
