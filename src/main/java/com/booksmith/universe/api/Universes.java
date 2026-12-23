package com.booksmith.universe.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * O que outros módulos podem pedir ao universo: o livro cria o seu universo ao nascer (ou entra num que já
 * existe), e o agente de continuidade lê as entidades para comparar com o texto. Quem chama já conferiu o dono
 * do livro.
 */
public interface Universes {

    /** Cria um universo vazio para o usuário e devolve o id. */
    UUID create(UUID ownerId, String name);

    /** Cria o caderno de um livro avulso (fichas, notas e imagens dele) e devolve o id. */
    UUID createForBook(UUID ownerId, String title);

    /** {@code book} (caderno de livro avulso), {@code universe}, {@code series} ou {@code collection}. */
    String kindOf(UUID ownerId, UUID universeId);

    /**
     * Muda o jeito do agrupamento ({@code book}, {@code universe}, {@code series} ou {@code collection}) e, se vier, o
     * nome. Quem chama conferiu que o caderno só tem esse livro quando vira {@code book}.
     */
    void regroup(UUID ownerId, UUID universeId, String kind, String name);

    /**
     * Copia fichas (personagens, lugares, fichas do mundo) de {@code from} para {@code into}, com as relações entre
     * elas. Devolve id antigo → id novo. Ids que não são de {@code from} são ignorados.
     */
    Map<UUID, UUID> copyEntities(UUID ownerId, UUID from, UUID into, java.util.Collection<UUID> entityIds);

    /** Confere que o universo existe e é do usuário; senão, 404 {@code universe_not_found}. */
    void requireOwned(UUID ownerId, UUID universeId);

    /** O nome do universo do dono (404 se não é dele ou está na lixeira). */
    String nameOf(UUID ownerId, UUID universeId);

    /** Leva o universo para a lixeira (some das listas e telas). Os livros dele, quem chama decide. */
    void trash(UUID ownerId, UUID universeId);

    /** Tira o universo da lixeira (ao restaurar um livro dele). Sem efeito se ele não está na lixeira. */
    void restore(UUID ownerId, UUID universeId);

    /**
     * Junta {@code from} em {@code into}: personagens, lugares e eventos da linha do tempo passam para
     * {@code into} (os eventos entram depois dos que já existiam) e {@code from} deixa de existir. Nada é
     * apagado: nomes repetidos ficam duplicados, para o autor decidir.
     */
    MergeResult merge(UUID ownerId, UUID from, UUID into);

    /**
     * Todos os nomes próprios do universo: o nome dele e os nomes e apelidos de personagens, lugares e fichas do
     * mundo (religiões, idiomas, organizações...). O corretor ortográfico nunca marca estes como erro.
     */
    java.util.Set<String> vocabulary(UUID universeId);

    /** URL de uma imagem da biblioteca do universo (fora da lixeira), para a exportação embutir no livro. */
    java.util.Optional<String> imageUrl(UUID universeId, UUID imageId);

    /**
     * O retrato de um personagem como referência para o gerador de ilustrações: a URL pública (https) quando a
     * imagem é servida pela internet, ou os bytes em base64 (desenvolvimento). Vazio se não tem retrato.
     */
    java.util.Optional<String> portraitReference(UUID universeId, UUID entityId);

    /** Uma imagem da biblioteca como referência para a IA: a URL pública (https) ou os bytes em base64. */
    java.util.Optional<String> imageReference(UUID universeId, UUID imageId);

    /**
     * Guarda na biblioteca do universo uma imagem gerada por IA (marcada como IA), ligada aos personagens. Com
     * {@code portraitFor}, ela vira o retrato desse personagem. Confere o dono e os limites da biblioteca.
     */
    GeneratedImage addGeneratedImage(UUID ownerId, UUID universeId, byte[] bytes, String contentType, String caption,
                                     List<UUID> entityIds, UUID portraitFor);

    /**
     * Guarda na biblioteca do universo uma imagem que veio de um arquivo do autor (as páginas de um livro pronto em
     * PDF). Confere o dono e os limites da biblioteca.
     */
    GeneratedImage addImportedImage(UUID ownerId, UUID universeId, byte[] bytes, String contentType, String caption);

    /**
     * Guarda na biblioteca do universo uma imagem enviada pelo autor ({@code dataUrl}: PNG, JPEG ou WebP em base64),
     * pelas mesmas conferências do envio da galeria, ligada aos personagens.
     */
    GeneratedImage addAuthorImage(UUID ownerId, UUID universeId, String dataUrl, String caption, List<UUID> entityIds);

    /** A ficha de um lugar do universo, resumida para o gerador de ilustrações. Vazio se não existe. */
    java.util.Optional<PlaceBrief> placeBrief(UUID universeId, UUID placeId);

    /** @param type tipo da ficha ("city", "building"…) ou null; {@code description}: descrição ou atmosfera */
    record PlaceBrief(UUID id, String name, String type, String description) {
    }

    /** Personagens e lugares do universo, com nomes, outros nomes e (para personagens) a aparência. */
    List<KnownEntity> entities(UUID universeId);

    /**
     * As fichas dos personagens, com os campos de texto preenchidos (personalidade, medos, história…), para a
     * revisão dos textos do livro (§4.11). O dono já foi conferido por quem chama.
     */
    List<CharacterSheet> characterSheets(UUID universeId);

    /**
     * Troca um texto da ficha: {@code name}, {@code aliases} (separados por vírgula) ou um campo de texto
     * (personalidade, medos…). Correções da revisão dos textos do livro; conferem o dono.
     */
    void replaceCharacterText(UUID ownerId, UUID characterId, String field, String text);

    /** Resumo do universo para as sugestões de IA, sem foco em nenhum personagem. */
    default Brief brief(UUID universeId) {
        return brief(universeId, null);
    }

    /**
     * Resumo do universo para as sugestões de IA: o que o construtor tem preenchido, quem são os personagens
     * (papel, ocupação, jeito, desejo), os lugares, as relações, as fichas do mundo e a linha do tempo. Com
     * {@code focusId}, as relações desse personagem vêm primeiro e ele sai da lista dos "outros" (a ficha dele já
     * está na tela). Quem chama já conferiu o dono.
     */
    Brief brief(UUID universeId, UUID focusId);

    /**
     * O resumo só com os personagens e lugares citados em {@code text} (nome, primeiro nome ou apelido, sem
     * diferença de acento): para a revisão do livro, que não precisa das fichas de quem não aparece nele.
     */
    Brief briefFor(UUID universeId, String text);

    /**
     * @param lines      "Rótulo: valor" do construtor de universo, na ordem dos passos
     * @param characters "Lia (protagonista) — barista; jeito: curiosa…; quer: descobrir…"
     * @param places     "Café do Porto (prédio): onde tudo começa…"
     * @param relations  "Lia é irmã de Tomás: brigaram depois do incêndio"
     * @param lore       "Religiões: A Maré (os mortos voltam com a maré)"
     * @param timeline   "Ano 312 — A grande enchente: a cidade baixa ficou submersa"
     */
    record Brief(String name, List<String> lines, List<String> characters, List<String> places,
                 List<String> relations, List<String> lore, List<String> timeline) {

        public Brief(String name, List<String> lines, List<String> characters, List<String> places) {
            this(name, lines, characters, places, List.of(), List.of(), List.of());
        }
    }

    /** @param duplicateNames nomes que já existiam no universo de destino (personagens e lugares) */
    record MergeResult(List<String> duplicateNames) {
    }

    /**
     * @param kind       {@code character} ou {@code place}
     * @param appearance campo do formulário de aparência → valor e rótulo (ex.: eyeColor → green, "Verdes")
     */
    /** @param fields chave do campo → texto (só os campos de texto preenchidos, na ordem da ficha) */
    record CharacterSheet(UUID id, String name, List<String> aliases, Map<String, String> fields) {
    }

    record KnownEntity(UUID id, String kind, String name, List<String> aliases, Map<String, Trait> appearance) {
    }

    record Trait(String value, String label) {
    }

    /** A imagem gerada já guardada na biblioteca. */
    record GeneratedImage(UUID id, String url, String caption) {
    }
}
