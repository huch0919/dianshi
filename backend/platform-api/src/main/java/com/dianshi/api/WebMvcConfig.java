package com.dianshi.api;

import java.util.ArrayList;
import java.util.List;

import com.dianshi.api.security.OwnershipChecker;
import com.dianshi.api.security.OwnershipInterceptor;
import com.dianshi.identity.auth.AuthInterceptor;
import com.dianshi.identity.auth.AuthProperties;
import com.dianshi.identity.auth.JwtTokenService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MVC 拦截器装配：先 JWT 鉴权（order 1），再资源归属校验（order 2），均拦截 /v1/**。
 * M1 阶段无 checker 实现，注册为空集合直接放行。
 * <p>
 * 匿名放行前缀取自 {@code dianshi.auth.public-prefixes}（002 移动端 T015）：开发默认 {@code /v1/auth/}，
 * 生产收紧为 {@code /v1/auth/wechat/}；{@code /actuator/}、{@code /error/} 始终放行。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    /** 与业务配置无关、始终匿名的运维端点前缀。 */
    private static final List<String> ALWAYS_PUBLIC_PREFIXES = List.of("/actuator/", "/error/");

    private final JwtTokenService jwtTokenService;
    private final List<OwnershipChecker> ownershipCheckers;
    private final List<String> publicPrefixes;

    public WebMvcConfig(JwtTokenService jwtTokenService,
                        ObjectProvider<OwnershipChecker> ownershipCheckers,
                        AuthProperties authProperties) {
        this.jwtTokenService = jwtTokenService;
        this.ownershipCheckers = ownershipCheckers.orderedStream().toList();
        List<String> merged = new ArrayList<>(authProperties.getPublicPrefixes());
        merged.addAll(ALWAYS_PUBLIC_PREFIXES);
        this.publicPrefixes = List.copyOf(merged);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(jwtTokenService, publicPrefixes))
                .addPathPatterns("/v1/**")
                .order(1);
        registry.addInterceptor(new OwnershipInterceptor(ownershipCheckers))
                .addPathPatterns("/v1/**")
                .order(2);
    }
}
