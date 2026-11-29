package com.booksmith.identity.internal.document;

/** CPF: só os dígitos e a conferência dos dois dígitos verificadores (regra da Receita). */
public final class Cpf {

    private Cpf() {
    }

    /** Os 11 dígitos, sem pontos e traço; null se não tem 11 dígitos. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String digits = raw.replaceAll("\\D", "");
        return digits.length() == 11 ? digits : null;
    }

    /** Os dígitos verificadores conferem e não é uma sequência repetida (111.111.111-11). */
    public static boolean valid(String digits) {
        if (digits == null || digits.length() != 11 || !digits.matches("\\d{11}") || digits.chars().distinct().count() == 1) {
            return false;
        }
        return check(digits, 9) == digits.charAt(9) - '0' && check(digits, 10) == digits.charAt(10) - '0';
    }

    private static int check(String digits, int length) {
        int sum = 0;
        for (int i = 0; i < length; i++) {
            sum += (digits.charAt(i) - '0') * (length + 1 - i);
        }
        int rest = (sum * 10) % 11;
        return rest == 10 ? 0 : rest;
    }

    /** "123.***.***-09": para logs e telas, nunca o número inteiro. */
    public static String masked(String digits) {
        return digits == null || digits.length() != 11 ? "***" : digits.substring(0, 3) + ".***.***-" + digits.substring(9);
    }
}
