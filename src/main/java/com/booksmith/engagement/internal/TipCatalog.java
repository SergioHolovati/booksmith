package com.booksmith.engagement.internal;

import com.booksmith.billing.api.Plan;

import java.util.List;
import java.util.Optional;

/**
 * As dicas "Você sabia que..." (01/01/2027): o popup ao abrir o app e a newsletter usam esta lista. Cada dica diz o
 * plano a partir do qual vale ({@code from}); quem está num plano abaixo vê a dica como "do plano X" (chamariz).
 * Só o que está aberto a todos em produção: Estante e novela entram quando abrirem. Texto curto, sem prometer o que o
 * plano não dá; o {@code help} é o artigo da ajuda que explica (slug), quando há.
 */
final class TipCatalog {

    /** @param from o primeiro plano que tem; @param help o artigo da ajuda (slug) ou null */
    record Tip(String id, Plan from, String pt, String en, String help) {
    }

    static final List<Tip> TIPS = List.of(
            new Tip("voz-leitura", Plan.GRATIS,
                    "Você sabia que pode pedir, falando, para o Booksmith ler o seu livro? Na tela do livro, toque em "
                            + "Comando de voz (ou Alt+V no computador) e diga \"leia o capítulo 3\" ou \"leia os dois "
                            + "últimos capítulos\". Dá para pausar e pular pela barra de baixo.",
                    "Did you know you can ask Booksmith, out loud, to read your book to you? On the book screen, tap "
                            + "Voice command (or Alt+V on a computer) and say \"read chapter 3\" or \"read the last two "
                            + "chapters\". You can pause and skip from the bar at the bottom.",
                    null),
            new Tip("voz-abrir", Plan.GRATIS,
                    "Você sabia que o comando de voz também abre capítulos? Diga \"abra o capítulo 5\" ou \"próximo "
                            + "capítulo\". Ele só lê e navega: nunca muda o seu texto.",
                    "Did you know voice commands can also open chapters? Say \"open chapter 5\" or \"next chapter\". "
                            + "It only reads and moves around: it never changes your text.",
                    null),
            new Tip("ditar", Plan.GRATIS,
                    "Você sabia que pode escrever falando? No editor, toque no microfone e dite. Diga \"vírgula\", "
                            + "\"ponto\" ou \"novo parágrafo\" para pontuar. O ditado usa o reconhecimento de voz do "
                            + "seu aparelho e não gasta usos de IA.",
                    "Did you know you can write by speaking? In the editor, tap the microphone and dictate. Say "
                            + "\"comma\", \"period\" or \"new paragraph\" to punctuate. Dictation uses your device's "
                            + "speech recognition and doesn't use AI requests.",
                    "ditar-texto"),
            new Tip("pontuar", Plan.ESCRITOR,
                    "Você sabia que, depois de ditar um trecho longo, a IA sugere vírgulas, pontos e parágrafos sem "
                            + "trocar as suas palavras? Você aceita uma sugestão de cada vez.",
                    "Did you know that after you dictate a long passage, the AI suggests commas, periods and "
                            + "paragraphs without changing your words? You accept one suggestion at a time.",
                    "ditar-texto"),
            new Tip("mencoes", Plan.GRATIS,
                    "Você sabia que, ao digitar @ e o nome de um personagem ou lugar no texto, ele fica ligado à ficha? "
                            + "Depois, um toque no nome mostra tudo o que você anotou sobre ele.",
                    "Did you know that typing @ and a character's or place's name links it to their profile? Later, "
                            + "one tap on the name shows everything you noted about them.",
                    "mencoes"),
            new Tip("trocar-nome", Plan.GRATIS,
                    "Você sabia que dá para trocar o nome de um personagem no livro inteiro de uma vez? Toque na lupa, "
                            + "busque o nome (com ou sem acento) e troque em todos os capítulos, com como desfazer.",
                    "Did you know you can rename a character across the whole book at once? Tap the magnifier, search "
                            + "for the name (with or without accents) and replace it in every chapter, with undo.",
                    "trocar-nome"),
            new Tip("versoes", Plan.GRATIS,
                    "Você sabia que cada capítulo guarda as versões anteriores? No editor, o ícone do relógio mostra o "
                            + "histórico e volta o texto para como estava.",
                    "Did you know every chapter keeps its earlier versions? In the editor, the clock icon shows the "
                            + "history and brings the text back to how it was.",
                    "versoes"),
            new Tip("lixeira", Plan.GRATIS,
                    "Você sabia que livros, capítulos e fichas apagados ficam 30 dias na lixeira? Em Perfil > Lixeira "
                            + "dá para recuperar.",
                    "Did you know deleted books, chapters and profiles stay in the trash for 30 days? You can restore "
                            + "them in Profile > Trash.",
                    "lixeira"),
            new Tip("plot-aberto", Plan.GRATIS,
                    "Você sabia que pode marcar uma ponta solta de propósito como \"plot em aberto\"? A revisão da IA "
                            + "para de apontar como furo até você marcar como resolvido.",
                    "Did you know you can mark a loose end you left on purpose as an \"open plot\"? The AI review stops "
                            + "flagging it as a plot hole until you mark it resolved.",
                    "revisao-da-ia"),
            new Tip("perguntar", Plan.GRATIS,
                    "Você sabia que pode fazer perguntas ao seu próprio livro? \"Em que capítulo a Lia conheceu o Rui?\" "
                            + "A resposta vem do que você escreveu.",
                    "Did you know you can ask your own book questions? \"In which chapter did Lia meet Rui?\" The answer "
                            + "comes from what you wrote.",
                    "pergunte-ao-livro"),
            new Tip("ideias", Plan.GRATIS,
                    "Você sabia que a IA dá ideias de cena e de nome quando você pede? Ela não escreve o livro por você: "
                            + "só sugere, e você escolhe o que usar.",
                    "Did you know the AI suggests scene and name ideas when you ask? It doesn't write the book for you: "
                            + "it only suggests, and you choose what to use.",
                    "ideias-da-ia"),
            new Tip("continuidade", Plan.GRATIS,
                    "Você sabia que a tela Continuidade compara o texto com as fichas e avisa quando a cor dos olhos "
                            + "muda ou um nome aparece escrito diferente? Sem gastar IA.",
                    "Did you know the Continuity screen compares your text with the profiles and warns you when eye "
                            + "color changes or a name is spelled differently? No AI used.",
                    "ficha-do-personagem"),
            new Tip("foco", Plan.GRATIS,
                    "Você sabia que o editor tem um modo foco? O ícone do olho esconde tudo menos o texto.",
                    "Did you know the editor has a focus mode? The eye icon hides everything but your text.",
                    null),
            new Tip("meta", Plan.GRATIS,
                    "Você sabia que pode definir quantas palavras quer escrever por dia? A tela inicial mostra o gráfico "
                            + "dos últimos 14 dias e quantos dias seguidos você cumpriu a meta.",
                    "Did you know you can set how many words you want to write each day? The home screen shows the "
                            + "last 14 days and your streak.",
                    "meta-diaria"),
            new Tip("desafio", Plan.GRATIS,
                    "Você sabia que todo mês tem um desafio de escrita? Na tela inicial, escolha uma meta de 5, 10, 30 "
                            + "ou 50 mil palavras. Conta só o que você escreveu.",
                    "Did you know there is a writing challenge every month? On the home screen, pick a goal of 5, 10, "
                            + "30 or 50 thousand words. Only what you wrote counts.",
                    null),
            new Tip("importar", Plan.GRATIS,
                    "Você sabia que dá para trazer um livro que já está no Word? Na tela do livro, Importar separa os "
                            + "capítulos pelos títulos e mostra a divisão antes de confirmar.",
                    "Did you know you can bring in a book you already have in Word? On the book screen, Import splits "
                            + "the chapters by their headings and shows you the split before confirming.",
                    "importar"),
            new Tip("sumario", Plan.GRATIS,
                    "Você sabia que pode criar todos os capítulos de uma vez a partir do sumário? Cole a lista e pronto.",
                    "Did you know you can create all the chapters at once from a table of contents? Paste the list and "
                            + "you're done.",
                    "criar-pelo-sumario"),
            new Tip("offline", Plan.GRATIS,
                    "Você sabia que dá para escrever sem internet? O texto fica salvo no aparelho e sobe sozinho quando "
                            + "a conexão volta.",
                    "Did you know you can write offline? Your text is saved on the device and syncs on its own when "
                            + "you're back online.",
                    "salvamento-e-offline"),
            new Tip("instalar", Plan.GRATIS,
                    "Você sabia que dá para instalar o Booksmith na tela inicial do celular, como um app? No navegador, "
                            + "use Adicionar à tela inicial.",
                    "Did you know you can install Booksmith on your phone's home screen, like an app? In your browser, "
                            + "use Add to Home Screen.",
                    "celular"),
            new Tip("notas", Plan.GRATIS,
                    "Você sabia que pode prender um lembrete a um trecho do texto? Selecione o trecho e toque em nota.",
                    "Did you know you can pin a reminder to a passage? Select the text and tap note.",
                    "notas"),
            new Tip("rodape", Plan.GRATIS,
                    "Você sabia que o editor faz notas de rodapé e quadros de destaque? Eles saem certinhos no PDF e no "
                            + "ePub.",
                    "Did you know the editor does footnotes and highlight boxes? They come out right in the PDF and "
                            + "the ePub.",
                    "notas-de-rodape"),
            new Tip("relacoes", Plan.GRATIS,
                    "Você sabia que as relações entre personagens viram um diagrama? Em Personagens > Relações, veja "
                            + "quem é parente, amigo ou rival de quem.",
                    "Did you know character relationships become a diagram? In Characters > Relationships, see who is "
                            + "family, friend or rival to whom.",
                    "ficha-do-personagem"),
            new Tip("poema", Plan.GRATIS,
                    "Você sabia que, num livro de poesia ou cordel, o editor conta as sílabas poéticas e confere a forma "
                            + "do soneto, do haicai ou da sextilha? Sem IA.",
                    "Did you know that in a poetry book the editor counts poetic syllables and checks the form of a "
                            + "sonnet or haiku? No AI needed.",
                    null),
            new Tip("duas-etapas", Plan.GRATIS,
                    "Você sabia que pode proteger a conta com a verificação em duas etapas? Ligue em Perfil: a cada "
                            + "entrada, um código chega no seu e-mail.",
                    "Did you know you can protect your account with two-step verification? Turn it on in Profile: each "
                            + "time you sign in, a code arrives in your email.",
                    "verificacao-em-duas-etapas"),
            new Tip("guia-publicar", Plan.GRATIS,
                    "Você sabia que o Booksmith tem um guia para publicar? ISBN, ficha catalográfica e o passo a passo "
                            + "no KDP, no Clube de Autores e na UICLAP, na tela do livro, em Publicar.",
                    "Did you know Booksmith has a publishing guide? ISBN, catalog record and the steps for KDP and "
                            + "other platforms, on the book screen under Publish.",
                    "guia-de-publicacao"),
            new Tip("diagramacao", Plan.GRATIS,
                    "Você sabia que pode escolher o tamanho da página, a fonte, as margens e um ornamento nos cantos do "
                            + "PDF? Na tela do livro, Baixar > Diagramação do PDF.",
                    "Did you know you can choose page size, font, margins and a corner ornament for the PDF? On the "
                            + "book screen, Download > PDF layout.",
                    "diagramacao"),
            new Tip("fotos-caderno", Plan.ESCRITOR,
                    "Você sabia que pode fotografar o seu caderno e a IA passa o texto para o livro, do jeito que você "
                            + "escreveu? Ótimo para poesias e rascunhos antigos. Na tela do livro, Importar > Fotos do "
                            + "caderno.",
                    "Did you know you can photograph your notebook and the AI types the text into your book, just as "
                            + "you wrote it? Great for poems and old drafts. On the book screen, Import > Notebook photos.",
                    "importar"),
            new Tip("agrupamentos", Plan.ESCRITOR,
                    "Você sabia que vários livros podem dividir as mesmas fichas? Monte um universo, uma série ou uma "
                            + "coleção em Faz parte de, na tela do livro.",
                    "Did you know several books can share the same profiles? Build a universe, a series or a collection "
                            + "under Part of, on the book screen.",
                    "universos"),
            new Tip("linha-tempo-ia", Plan.ESCRITOR,
                    "Você sabia que a IA lê os capítulos e sugere os acontecimentos da linha do tempo, do livro inteiro "
                            + "ou de um personagem?",
                    "Did you know the AI reads your chapters and suggests timeline events, for the whole book or for one "
                            + "character?",
                    null),
            new Tip("ilustrar", Plan.ESCRITOR,
                    "Você sabia que a IA faz retratos dos personagens e cenas a partir das fichas? Na ficha ou no "
                            + "capítulo, toque em Ilustrar.",
                    "Did you know the AI makes character portraits and scenes from your profiles? On the profile or the "
                            + "chapter, tap Illustrate.",
                    "ilustracoes-com-ia"),
            new Tip("revisao-precisa", Plan.ESCRITOR,
                    "Você sabia que a revisão precisa usa o modelo de IA mais forte para gramática, estilo e coerência? "
                            + "No editor, Revisão do capítulo > Revisão precisa.",
                    "Did you know the precise review uses the strongest AI model for grammar, style and consistency? In "
                            + "the editor, Chapter review > Precise review.",
                    "revisao-da-ia"),
            new Tip("reescrever", Plan.ESCRITOR,
                    "Você sabia que pode pedir uma versão revisada do capítulo inteiro e comparar com a sua, parágrafo "
                            + "por parágrafo? Só entra o que você aceitar.",
                    "Did you know you can ask for a revised version of the whole chapter and compare it with yours, "
                            + "paragraph by paragraph? Only what you accept goes in.",
                    "reescrever-capitulo"),
            new Tip("epub", Plan.ESCRITOR,
                    "Você sabia que o Booksmith gera o ePub, o formato da Amazon KDP, do Kobo e do Google Play Livros? "
                            + "Na tela do livro, Baixar > ePub.",
                    "Did you know Booksmith creates the ePub, the format used by Amazon KDP, Kobo and Google Play Books? "
                            + "On the book screen, Download > ePub.",
                    "exportar"),
            new Tip("drive", Plan.ESCRITOR,
                    "Você sabia que pode ter uma cópia automática dos seus livros no Google Drive? Ligue no Perfil, em "
                            + "Backup no Google Drive.",
                    "Did you know you can keep an automatic copy of your books in Google Drive? Turn it on in your "
                            + "Profile, under Google Drive backup.",
                    "backup-google-drive"),
            new Tip("grafica", Plan.AUTOR,
                    "Você sabia que o Booksmith gera o PDF e a capa com lombada no formato que a gráfica pede (PDF/X, "
                            + "CMYK)? Na tela do livro, Baixar > PDF para gráfica.",
                    "Did you know Booksmith creates the PDF and the cover with spine in the format printers ask for "
                            + "(PDF/X, CMYK)? On the book screen, Download > Print PDF.",
                    "capa-para-grafica"),
            new Tip("capa-ia", Plan.AUTOR,
                    "Você sabia que a IA pode sugerir a capa a partir de um capítulo do seu livro? Na tela do livro, "
                            + "Capa.",
                    "Did you know the AI can suggest a cover based on a chapter of your book? On the book screen, Cover.",
                    "capa"),
            new Tip("divulgar", Plan.AUTOR_PLUS,
                    "Você sabia que um agente de marketing pode ajudar a divulgar o seu livro? Ele pesquisa clubes de "
                            + "leitura, podcasts e eventos da sua região e monta posts com imagem. Nada muda sem você "
                            + "aceitar. Na tela do livro, Divulgar.",
                    "Did you know a marketing agent can help you promote your book? It researches book clubs, podcasts "
                            + "and events near you and builds posts with images. Nothing changes until you accept. On "
                            + "the book screen, Promote.",
                    "divulgar"));

    private TipCatalog() {
    }

    static Optional<Tip> find(String id) {
        return TIPS.stream().filter(t -> t.id().equals(id)).findFirst();
    }

    /** O nome do plano no idioma (o do enum é em português). */
    static String label(Plan plan, boolean en) {
        if (!en) {
            return plan.label();
        }
        return switch (plan) {
            case GRATIS -> "Free";
            case ESCRITOR -> "Writer";
            case AUTOR -> "Author";
            case AUTOR_PLUS -> "Author+";
        };
    }

    /** O plano tem a dica? A ordem dos planos é a do enum (Grátis, Escritor, Autor, Autor+). */
    static boolean includedIn(Tip tip, Plan plan) {
        return plan.ordinal() >= tip.from().ordinal();
    }
}
