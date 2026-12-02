package com.booksmith.common.i18n;

import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Idioma do pedido pelo {@code Accept-Language} (o app manda o idioma escolhido; sem cabeçalho, português) e as
 * traduções das mensagens de erro ({@code i18n/problems_en.properties}, pelo código do erro) e das de validação dos
 * formulários ({@code i18n/validation_en.properties}, pela mensagem em português).
 */
@Configuration
class I18nConfig {

    @Bean
    LocaleResolver localeResolver() {
        AcceptHeaderLocaleResolver resolver = new AcceptHeaderLocaleResolver();
        resolver.setDefaultLocale(AppLocale.PT_BR);
        resolver.setSupportedLocales(List.of(AppLocale.PT_BR, Locale.ENGLISH));
        return resolver;
    }

    @Bean
    MessageSource messageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasenames("i18n/problems", "i18n/validation");
        source.setDefaultEncoding(StandardCharsets.UTF_8.name());
        // Sem tradução: fica o texto em português da exceção (não cai no idioma do servidor)
        source.setFallbackToSystemLocale(false);
        // Apóstrofo do inglês ("can't") sem escapar, quando a mensagem não tem parâmetros
        source.setAlwaysUseMessageFormat(false);
        return source;
    }
}
