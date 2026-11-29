package com.booksmith.identity.internal.document;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Verificação do CPF.
 *
 * @param provider {@code serpro} (Consulta CPF v3), {@code fake} (desenvolvimento e testes) ou {@code off} (sem
 *                 contrato: o CPF é guardado só com os dígitos conferidos e a idade fica sem confirmação)
 */
@ConfigurationProperties("booksmith.cpf")
public record CpfProperties(String provider, Serpro serpro) {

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
