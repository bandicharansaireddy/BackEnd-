package com.freshmart.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@Profile("render")
class RenderStorefront implements WebMvcConfigurer {
    private static final String[] PAGE_ROUTES = {
        "/", "/shop", "/customerhome", "/product/{id:[0-9]+}", "/cart", "/checkout", "/orders",
        "/admin", "/admin/login", "/about", "/contact", "/privacy", "/terms", "/login",
        "/register", "/forgot-password", "/verify-otp", "/reset-password", "/account"
    };

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String route : PAGE_ROUTES) {
            registry.addViewController(route).setViewName("forward:/index.html");
        }
    }

    @Bean
    @Order(0)
    SecurityFilterChain storefrontSecurity(HttpSecurity http) throws Exception {
        String[] paths = java.util.Arrays.copyOf(PAGE_ROUTES, PAGE_ROUTES.length + 3);
        paths[PAGE_ROUTES.length] = "/index.html";
        paths[PAGE_ROUTES.length + 1] = "/assets/**";
        paths[PAGE_ROUTES.length + 2] = "/favicon.ico";
        return http.securityMatcher(paths)
            .authorizeHttpRequests(requests -> requests
                .requestMatchers(HttpMethod.GET, paths).permitAll()
                .requestMatchers(HttpMethod.HEAD, paths).permitAll()
                .anyRequest().denyAll())
            .build();
    }
}
