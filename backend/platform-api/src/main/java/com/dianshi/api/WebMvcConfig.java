package com.dianshi.api;

import java.util.List;

import com.dianshi.api.security.OwnershipChecker;
import com.dianshi.api.security.OwnershipInterceptor;
import com.dianshi.identity.auth.AuthInterceptor;
import com.dianshi.identity.auth.JwtTokenService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * MVC 拦截器装配：先 JWT 鉴权（order 1），再资源归属校验（order 2），均拦截 /v1/**。
 * M1 阶段无 checker 实现，注册为空集合直接放行。
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final JwtTokenService jwtTokenService;
    private final List<OwnershipChecker> ownershipCheckers;

    public WebMvcConfig(JwtTokenService jwtTokenService, ObjectProvider<OwnershipChecker> ownershipCheckers) {
        this.jwtTokenService = jwtTokenService;
        this.ownershipCheckers = ownershipCheckers.orderedStream().toList();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthInterceptor(jwtTokenService))
                .addPathPatterns("/v1/**")
                .order(1);
        registry.addInterceptor(new OwnershipInterceptor(ownershipCheckers))
                .addPathPatterns("/v1/**")
                .order(2);
    }
}
