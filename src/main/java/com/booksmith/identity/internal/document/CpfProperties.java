package com.booksmith.identity.internal.document;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Verificação do CPF.
 *
 * @param provider {@code serpro} (Consulta CPF v3), {@code fake} (desenvolvimento e testes) ou {@code off} (sem
 *                 contrato: o CPF é guardado só com os dígitos conferidos e a idade fica sem confirmação)
 * @param requireVerified true = assinatura e créditos só com o CPF conferido no provedor; false (12/12/2026, até a
 *                        Serpro entrar) = basta o CPF com os dígitos certos (a idade é a da data de nascimento). A
 *                        faixa 18 da Estante exige a conferência sempre (o ECA Digital não aceita autodeclaração)
 */
@ConfigurationProperties("booksmith.cpf")
public record CpfProperties(String provider, Serpro serpro, boolean requireVerified) {

    /**
     * @param baseUrl        {@code https://gateway.apiserpro.serpro.gov.br/consulta-cpf-df/v3} (o trial troca por
     *                       {@code consulta-cpf-df-trial/v3})
     * @param tokenUrl       {@code https://gateway.apiserpro.serpro.gov.br/token}
     * @param consumerKey    da Área do Cliente do Serpro (segredo, só no .env)
     * @param consumerSecret idem
     */
    public record Serpro(String baseUrl, String tokenUrl, String consumerKey, String consumerSecret) {
    }
}
