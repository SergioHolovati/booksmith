package com.booksmith.shelf.web;

import com.booksmith.common.error.ApiException;
import com.booksmith.identity.api.AuthenticatedUser;
import com.booksmith.identity.api.CurrentUser;
import com.booksmith.shelf.internal.ShelfAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * A Estante fechada ao público ({@link ShelfAccess}): a leitura, o compartilhamento, o sitemap e a publicação dos
 * livros respondem 404 para quem não está na lista, como se não existissem. O {@code /shelf/status} fica de fora:
 * é por ele que o app sabe se mostra a Estante.
 */
@Configuration
@RequiredArgsConstructor
class ShelfGate implements WebMvcConfigurer, HandlerInterceptor {

    private final ShelfAccess access;
    private final CurrentUser currentUser;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this)
                .addPathPatterns("/api/v1/shelf/**", "/api/v1/books/*/publication", "/api/v1/books/*/publication/**")
                .excludePathPatterns("/api/v1/shelf/status");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!access.open(currentUser.find().map(AuthenticatedUser::id))) {
            throw ApiException.notFound("shelf_closed", "A Estante ainda não está aberta.");
        }
        return true;
    }
}
