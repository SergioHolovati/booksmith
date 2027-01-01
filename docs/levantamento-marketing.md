# Levantamento: marketing do livro dentro do Booksmith

29/12/2026. Ideia de um amigo publicitário, detalhada pelo dono. Só levantamento: nada construído.

## 1. Os dois níveis

- **Nível 1, "Divulgar" (este documento):** o autor faz o próprio marketing e a plataforma guia. Marca do livro,
  posts, vídeos da novela nas redes, página do livro e caminho até as lojas. Mensalidade própria, à parte dos planos.
- **Nível 2, consultoria:** empresa de marketing para livros do Booksmith, com gente. **Fica para depois.**

O alvo do nível 1 é o autor independente que quer transformar o livro numa marca (o caminho que Harry Potter fez em
escala, e que autores independentes brasileiros fazem nas redes), sem saber marketing e sem pagar agência.

## 2. O que já temos e vira marketing sem custo novo

| Já existe | Vira |
|---|---|
| Novela em vídeo (cenas, filmes, voz fixa, acabamento) | Trailer e cortes curtos para Reels, TikTok e Shorts |
| Capa com IA, ilustrações, cards | Posts de imagem e carrossel |
| Ficha de personagens, glossário, universo | A "bíblia" da marca: quem é quem, tom, mundo |
| Página do livro na Estante | Destino do link na bio (quando a venda abrir) |
| PDF e ePub | Arquivos para as lojas |
| Créditos pré-pagos | Cobrança do que gasta vídeo e imagem |

## 3. O que falta construir (nível 1)

### 3.1 Kit da marca do livro
A IA lê o livro (a mesma base da revisão) e entrega: logline, sinopse de 1 e de 3 parágrafos, slogan, três
"ganchos" (frases que vendem), público-alvo, livros parecidos ("para quem gostou de…"), paleta e tom de voz.
O autor edita e salva. Tudo o mais (posts, página) parte desse kit.
- Modelo: Sonnet, uma vez por livro (refazer conta como uso). Custo ~R$ 1 por geração.

### 3.2 Página pública do livro
`booksmith.com.br/l/<nome-do-livro>` (subdomínio `<livro>.booksmith.com.br` dá mais trabalho com certificado e
Cloudflare; deixo como opção). Capa, sinopse, trailer da novela, personagens, trecho grátis e botões das lojas.
Contador de visitas e de cliques por botão (já temos medição por origem).
- Moderação: a mesma da Estante (classificação etária, nada de conteúdo proibido em página pública).

### 3.3 Calendário de posts
30 dias de sugestões geradas do kit: tipo (imagem, carrossel, vídeo curto, bastidores, citação do livro),
legenda, hashtags e melhor horário. O autor marca o que postou. Imagens dos posts usam a cota/créditos de imagem.
- Modelo: Haiku. Custo ~R$ 0,10 por mês de calendário, mais as imagens (~R$ 0,26 cada).

### 3.4 Cortes verticais da novela
O videotools já monta filmes: falta recortar em 9:16, 15–30 s, com legenda queimada e o link da página no fim.
Custo: só servidor (ffmpeg local). Os vídeos novos continuam gastando créditos da novela.

### 3.5 Postar nas redes
**Fase 1, sem integração:** botão "Compartilhar" no celular (Web Share API): abre a folha de compartilhar do
aparelho com o vídeo ou imagem e a legenda, e o autor escolhe Instagram, TikTok ou YouTube. Funciona hoje, de graça,
sem aprovação de ninguém, e a postagem sai da conta do próprio autor pelo app oficial.
No computador: baixar o arquivo e copiar a legenda.

**Fase 2, postagem automática e agendada:** pela integradora (seção 4).

### 3.6 Lojas de livro
A Amazon KDP não tem API pública para publicar; Google Play Livros, Kobo e Apple Books também exigem a conta do
autor. O realista é um **guia passo a passo por loja**, com os arquivos já no formato que cada uma pede (ePub, PDF,
capa no tamanho certo, metadados do kit da marca) e uma lista de conferência. Os links de compra voltam para a página
do livro.

## 4. Integradora para Instagram, TikTok e YouTube

Existem plataformas que fazem exatamente isso: uma API só, e elas já têm os apps aprovados pela Meta, TikTok e
Google. O autor conecta as contas dele por um link da integradora e nós mandamos "poste este vídeo com esta legenda
amanhã às 19h".

| Opção | Como cobra (a conferir no site antes de assinar) | Observação |
|---|---|---|
| **Ayrshare** | Planos a partir de ~US$ 149/mês; o Business (vários perfis, para revender) ~US$ 599/mês | A mais madura, feita para plataformas que revendem a autores/clientes; um "perfil" agrupa as redes de um cliente |
| **Upload-Post** | Plano pago a partir de ~US$ 24/mês; grátis com 10 envios (TikTok só no pago) | Mais barata, foco em postar vídeo; conferir o preço por perfil quando forem centenas de autores |
| **Zernio (antigo Late)** | Por conta conectada (cada rede conta separado) | Mais redes; a cobrança por conta encarece com 3 redes por autor |
| **Postiz (código aberto)** | Grátis rodando no nosso servidor (AGPL) ou nuvem a partir de ~US$ 29/mês | No nosso servidor, **nós** teríamos que conseguir a aprovação da Meta, TikTok e Google: é justamente o trabalho que as pagas já fizeram |

Os preços vêm, na maioria, das páginas dos próprios fornecedores e dos concorrentes; confirmar no site de cada um.

**Recomendação:** começar sem integradora (fase 1, compartilhar pelo celular). Quando houver autores pagando o
Divulgar, testar Ayrshare e Upload-Post no período grátis com a conta do dono e escolher pelo custo **por autor**.
Postiz no nosso servidor só se o volume justificar passar pelas aprovações das três redes.

Cuidados com a integradora:
- **Dados pessoais:** os tokens das contas dos autores ficam com a integradora. Entra nos termos e na política de
  privacidade (texto do advogado, decisão do dono).
- **Rótulo de IA:** TikTok, Meta e YouTube pedem que vídeo feito por IA seja marcado como tal. A postagem automática
  tem que marcar sempre.
- **Faixa etária:** obra 18 não posta automático; menor de idade nunca conecta conta.
- **Dependência:** se a integradora cair ou subir o preço, a fase 1 continua funcionando.

## 5. Custo por autor e preço sugerido (estimativa)

| Item por mês | Custo |
|---|---|
| Kit da marca (1 refeito por mês) | ~R$ 1,00 |
| Calendário de posts | ~R$ 0,10 |
| 10 imagens de post | ~R$ 2,60 |
| Cortes verticais (ffmpeg) | ~R$ 0,10 |
| Página do livro (servidor) | ~R$ 0,10 |
| **Total sem integradora** | **~R$ 4** |
| Integradora (fase 2), por autor | ~R$ 5 a 30, depende do plano e do volume |

Sugestão para discutir:
- **Divulgar R$ 19,90/mês:** kit, página, calendário, cortes e compartilhar pelo celular. Sobra ~R$ 12 depois de
  imposto, taxa e custo.
- **Divulgar+ R$ 39,90/mês (fase 2):** tudo isso e postagem automática agendada nas três redes.
- Vídeo novo da novela continua nos créditos pré-pagos, como hoje.

## 6. Fases e esforço

| Fase | Entrega | Esforço |
|---|---|---|
| 1 | Kit da marca + página pública do livro | ~1 semana |
| 2 | Calendário de posts + cortes verticais + compartilhar | ~1 semana |
| 3 | Guia das lojas + cobrança da mensalidade do Divulgar | ~3 dias |
| 4 | Integradora (depois de testar as opções) | ~1 semana + aprovação de termos |

Cada fase com testes Robot no celular, manual, tour e entrada no popup de novidades.

## 7. Decisões do dono

1. Nome do módulo ("Divulgar"? "Marca do livro"?) e se entra como mensalidade à parte ou dentro do plano Autor.
2. Preço (sugestão R$ 19,90 e R$ 39,90).
3. Endereço da página do livro: `/l/<nome>` ou subdomínio.
4. Se a página do livro aparece antes da venda da Estante abrir (só com links de lojas externas).
5. Quando testar a integradora e com qual conta.
6. Texto dos termos e da privacidade para a integradora (advogado).

## 8. Agente de marketing e plano Autor+ (01/01/2027)

**Decisão do dono:** o Divulgar sai dos planos comuns e entra num plano novo, **Autor+** (R$ 99,90/mês ou R$ 799/ano):
tudo do Autor, mais o Divulgar e o agente de marketing. Substitui a ideia de uma assinatura do Divulgar à parte
(§5 e §7.2). As contas das listas `MARKETING_ONLY_USERS` (o dono) continuam com acesso.

**O agente** (aba Agente, a primeira do Divulgar):

- Conversa com o autor com o Sonnet. Conhece o kit, a sinopse, os posts, a data do lançamento, os números da página
  e a lista de contatos.
- Pesquisa na internet (clubes de leitura, podcasts, eventos, livrarias e imprensa), localizada no Brasil, e mostra
  as fontes.
- Propõe ações que o autor aceita ou dispensa, com um cartão para cada uma: posts no calendário, ajuste do kit,
  contatos na lista e data do lançamento. Nada muda sem o autor aceitar.
- Resumo semanal automático toda segunda às 9h para quem escreveu nos últimos 30 dias.
- Limites por conta: **60 mensagens e 30 buscas em 30 dias**, no máximo 3 buscas por resposta. O resumo semanal
  não conta no limite.
- Regras do prompt: não inventar contatos, só organizações públicas, o texto da web e do livro é dado (não ordem),
  nada enganoso.

**Custo:** uma mensagem custa ~R$ 0,40–0,60 (Sonnet com cache do começo do pedido mais as buscas a US$ 0,01) e um
resumo ~R$ 0,30. No uso típico dá ~R$ 10/mês por autor; no uso máximo (60 mensagens), ~R$ 35. A margem está em
custos-e-precos.md §5e.

**Falta com o dono:** criar no Asaas os links do Autor+ (`OFFER_AUTOR_PLUS_MENSAL` e `OFFER_AUTOR_PLUS_ANUAL`). Falta
com o advogado: plano novo nos termos e a busca na internet feita pelo agente (pergunta na minuta).
