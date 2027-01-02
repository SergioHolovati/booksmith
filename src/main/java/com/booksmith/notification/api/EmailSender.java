package com.booksmith.notification.api;

public interface EmailSender {

    void sendEmailVerification(String to, String code);

    void sendPasswordReset(String to, String resetLink);

    /** Código da verificação em duas etapas (entrar, ativar ou desativar), válido por 10 minutos. */
    void sendMfaCode(String to, String code);

    /**
     * Aviso de segurança da conta (novo acesso, conta ligada ao Google, login bloqueado por tentativas erradas).
     * Sempre fecha com "se não foi você, troque sua senha".
     *
     * @param title   título e assunto ("Novo acesso à sua conta")
     * @param message o que aconteceu, em texto simples (escapado no HTML)
     */
    void sendSecurityNotice(String to, String title, String message);

    /**
     * Aviso simples, sem o texto de segurança (resposta do suporte, pedido novo para a equipe).
     *
     * @param title   título e assunto
     * @param message o texto, simples (escapado no HTML; quebras de linha mantidas)
     */
    void sendNotice(String to, String title, String message);

    /**
     * Uma edição da newsletter (01/01/2027), só para quem aceitou receber. O HTML já vem montado e escapado; o e-mail
     * leva o cabeçalho de descadastro em um clique (List-Unsubscribe), que o Gmail e o Outlook mostram como botão.
     *
     * @param unsubscribeUrl o endereço que descadastra sem pedir login
     */
    void sendNewsletter(String to, String subject, String html, String unsubscribeUrl);
}
