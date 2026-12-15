package com.agentflow.service;

import com.agentflow.config.AgentFlowProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TechStackCatalogServiceTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldReturnBuiltinListWhenRemoteDisabled() {
        AgentFlowProperties props = new AgentFlowProperties();
        props.getCatalog().setRemoteEnabled(false);
        TechStackCatalogService service = new TechStackCatalogService(props);

        TechStackCatalogService.Catalog catalog = service.catalog(null);

        assertFalse(catalog.remoteUsed());
        assertTrue(catalog.items().size() > 30, "内置列表应包含主流技术栈");
        assertTrue(catalog.items().stream().anyMatch(o -> o.name().equals("Spring Boot 3") && "builtin".equals(o.source())));
        assertTrue(catalog.items().stream().allMatch(o -> "builtin".equals(o.source())));
    }

    @Test
    void shouldFallbackToBuiltinWhenRemoteUnreachable() {
        AgentFlowProperties props = new AgentFlowProperties();
        props.getCatalog().setRemoteEnabled(true);
        props.getCatalog().setTimeoutSeconds(1);
        props.getCatalog().setRemoteUrl("http://127.0.0.1:1/unreachable");
        TechStackCatalogService service = new TechStackCatalogService(props);

        TechStackCatalogService.Catalog catalog = service.catalog(null);

        assertFalse(catalog.remoteUsed(), "在线查询失败时 remoteUsed 应为 false");
        assertTrue(catalog.items().size() > 30, "在线失败应回退到内置列表");
        assertTrue(catalog.items().stream().allMatch(o -> "builtin".equals(o.source())));
    }

    @Test
    void shouldMergeRemoteFrameworksDedupeAndCache() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        String body = """
                {"items":[
                  {"name":"spring-boot","description":"Spring Boot helps you create stand-alone Spring applications","language":"Java","stargazers_count":78000},
                  {"name":"django","description":"The Web framework for perfectionists with deadlines.","language":"Python","stargazers_count":82000},
                  {"name":"actix-web","description":"Actix Web is a powerful, pragmatic, and extremely fast web framework for Rust.","language":"Rust","stargazers_count":22000}
                ]}
                """;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            hits.incrementAndGet();
            byte[] resp = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();

        AgentFlowProperties props = new AgentFlowProperties();
        props.getCatalog().setRemoteEnabled(true);
        props.getCatalog().setRemoteUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/search");

        TechStackCatalogService service = new TechStackCatalogService(props);
        TechStackCatalogService.Catalog first = service.catalog(null);

        assertTrue(first.remoteUsed());
        assertNotNull(first.fetchedAt());
        assertEquals(1, hits.get());

        // spring-boot / django 与内置项（Spring Boot 3、Django）归一去重，保留内置版本
        assertTrue(first.items().stream().anyMatch(o -> o.name().equals("Spring Boot 3") && "builtin".equals(o.source())));
        assertTrue(first.items().stream().noneMatch(o -> o.name().equals("spring-boot")));
        assertTrue(first.items().stream().noneMatch(o -> o.name().equals("django")));
        // 内置列表里没有的（actix-web）合并进来，带热度与来源
        TechStackCatalogService.Option actix = first.items().stream()
                .filter(o -> o.name().equals("actix-web")).findFirst().orElse(null);
        assertNotNull(actix, "远程新框架应合并进目录");
        assertEquals("github", actix.source());
        assertEquals(22000, actix.stars());
        assertEquals("GitHub 热门框架", actix.category());

        // 第二次调用命中缓存，不再请求外部数据源
        TechStackCatalogService.Catalog second = service.catalog(null);
        assertEquals(1, hits.get(), "缓存期内不应重复请求外部数据源");
        assertEquals(first.items().size(), second.items().size());
    }

    @Test
    void shouldFilterFuzzily() {
        AgentFlowProperties props = new AgentFlowProperties();
        props.getCatalog().setRemoteEnabled(false);
        TechStackCatalogService service = new TechStackCatalogService(props);

        // 子序列模糊匹配："sprng" 只命中 Spring 系列（子序列只作用于名称，不跨描述乱匹配）
        TechStackCatalogService.Catalog spring = service.catalog("sprng");
        assertFalse(spring.items().isEmpty());
        assertTrue(spring.items().stream().anyMatch(o -> o.name().startsWith("Spring")));
        assertTrue(spring.items().stream().noneMatch(o -> o.name().equals("MyBatis")));

        // 普通关键字过滤：mysql 相关项，且名称命中的 MySQL 8 排最前，不会误匹配 MyBatis
        TechStackCatalogService.Catalog mysql = service.catalog("mysql");
        assertEquals("MySQL 8", mysql.items().get(0).name());
        assertTrue(mysql.items().stream().anyMatch(o -> o.name().equals("MySQL 8")));
        assertTrue(mysql.items().stream().noneMatch(o -> o.name().equals("Redis")));
        assertTrue(mysql.items().stream().noneMatch(o -> o.name().equals("MyBatis")));
        assertTrue(mysql.items().stream().noneMatch(o -> o.name().equals("SQLAlchemy")));

        // 多词匹配（同时命中）
        assertTrue(TechStackCatalogService.fuzzyMatch("spring boot 3 后端框架", "spring 后端"));
        assertTrue(TechStackCatalogService.fuzzyMatch("mysql 8 数据库 最常用的开源关系型数据库", "mysql 关系型"));
        assertFalse(TechStackCatalogService.fuzzyMatch("mysql 8 数据库", "zzz"));
        assertFalse(TechStackCatalogService.fuzzyMatch("spring boot 3", "spring zzz"));
        assertTrue(TechStackCatalogService.fuzzyMatch("anything", ""));
    }
}
