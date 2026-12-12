package com.booksmith;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * As configurações ({@code @ConfigurationProperties}) em record têm um só construtor: com um segundo (ex.: um atalho
 * para os testes), o Spring não sabe qual usar e a API não sobe em produção. Nenhum teste sobe a API inteira, então
 * esta conferência pega o erro antes do deploy.
 */
class ConfigurationPropertiesTest {

    @Test
    void everyConfigurationRecordHasASingleConstructor() throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(ConfigurationProperties.class));
        List<String> found = new ArrayList<>();
        List<String> wrong = new ArrayList<>();
        for (var candidate : scanner.findCandidateComponents("com.booksmith")) {
            Class<?> type = Class.forName(candidate.getBeanClassName());
            found.add(type.getSimpleName());
            if (type.isRecord() && type.getDeclaredConstructors().length != 1) {
                wrong.add(type.getName());
            }
        }
        assertThat(found).contains("RateLimitProperties", "AlertProperties");
        assertThat(wrong).as("records de configuração com mais de um construtor").isEmpty();
    }
}
