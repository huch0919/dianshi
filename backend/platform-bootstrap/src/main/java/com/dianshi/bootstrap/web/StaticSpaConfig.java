package com.dianshi.bootstrap.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * 前端静态资源托管（SPA）：把 {@code frontend/dist} 挂到 {@code /**}，并对无扩展名的前端路由
 * 回退 {@code index.html}；{@code /v1}、{@code /internal}、{@code /actuator} 前缀不做回退，
 * 保持接口原有的 401/404 语义。目录不存在时跳过托管（不影响纯 API 启动）。
 */
@Configuration
public class StaticSpaConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(StaticSpaConfig.class);

    private final String staticDir;

    public StaticSpaConfig(@Value("${dianshi.web.static-dir:frontend/dist}") String staticDir) {
        this.staticDir = staticDir;
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        // 根路径显式转发到 index.html（/** 资源处理器对空路径的匹配行为随版本而异，这里显式兜底）
        registry.addViewController("/").setViewName("forward:/index.html");
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        Path root = Paths.get(staticDir).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            log.warn("前端静态目录不存在，跳过托管：{}（先执行 cd frontend && npm run build）", root);
            return;
        }
        registry.addResourceHandler("/**")
                .addResourceLocations(root.toUri().toString())
                .resourceChain(true)
                .addResolver(new SpaFallbackResolver());
        log.info("前端静态资源已托管：{} -> http://localhost:8080/", root);
    }

    /**
     * 先按真实文件解析；未命中时，无扩展名的非接口路径回退 index.html。
     */
    static final class SpaFallbackResolver extends PathResourceResolver {

        @Override
        protected Resource getResource(String resourcePath, Resource location) throws IOException {
            // 根路径与目录路径不交给父类（目录本身 isReadable=true，会被当成文件而读取失败）
            if (resourcePath == null || resourcePath.isEmpty() || resourcePath.endsWith("/")) {
                return indexOrNull(location);
            }
            Resource resource = super.getResource(resourcePath, location);
            if (resource != null) {
                return resource;
            }
            return isSpaRoute(resourcePath) ? indexOrNull(location) : null;
        }

        private static Resource indexOrNull(Resource location) throws IOException {
            Resource index = location.createRelative("index.html");
            return index.exists() && index.isReadable() ? index : null;
        }

        private static boolean isSpaRoute(String path) {
            if (path == null || path.isEmpty()) {
                return true;
            }
            if (path.indexOf('.') >= 0) {
                return false;
            }
            return !path.startsWith("v1") && !path.startsWith("internal") && !path.startsWith("actuator");
        }
    }
}
