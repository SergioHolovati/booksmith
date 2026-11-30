"""
Massa de dados da Estante no ambiente LOCAL (nunca em produção): autores com obras publicadas, leitores que seguem,
guardam, curtem e comentam (no capítulo e em parágrafos) e uma denúncia na fila da moderação.

Uso (com o ambiente local no ar: scripts\\iniciar.ps1):
    python scripts\\massa-estante.py

Pode rodar de novo: contas e livros que já existem são reaproveitados (nada é duplicado). Todas as contas usam a
senha abaixo; o login local não pede a verificação em duas etapas (MFA_REQUIRED=false no iniciar.ps1).
"""
import json
import subprocess
import sys
import urllib.error
import urllib.request

API = "http://localhost:8090/api/v1"
SENHA = "Pena#Tinta2026"
CONVITE = "MASSA-ESTANTE"
PSQL = ["docker", "exec", "-i", "booksmith-postgres-1", "psql", "-U", "booksmith", "-d", "booksmith",
        "-v", "ON_ERROR_STOP=1", "-tA"]

if not API.startswith("http://localhost"):
    sys.exit("Só no ambiente local.")


def psql(sql, **variables):
    args = list(PSQL)
    for name, value in variables.items():
        args += ["-v", f"{name}={value}"]
    result = subprocess.run(args, input=sql, capture_output=True, text=True, encoding="utf-8", timeout=30)
    if result.returncode != 0:
        raise RuntimeError(result.stderr.strip())
    return result.stdout.strip()


def call(method, path, body=None, token=None, ok=(200, 201, 204)):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(API + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            raw = response.read()
            return response.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as e:
        raw = e.read()
        payload = json.loads(raw) if raw else None
        if e.code in ok:
            return e.code, payload
        raise RuntimeError(f"{method} {path} -> {e.code}: {payload}") from None


# ---------- contas ----------

def account(email, first, last, pen=None, bio=None, genres=("Fantasia",)):
    status, _ = call("POST", "/auth/register", {
        "firstName": first, "lastName": last, "email": email, "password": SENHA, "birthDate": "1992-03-14",
        "inviteCode": CONVITE, "acceptTerms": True}, ok=(201, 409))
    psql("update identity.users set email_verified = true, email_verification_code_hash = null "
         "where lower(email) = lower(:'email');", email=email)
    _, login = call("POST", "/auth/login", {"email": email, "password": SENHA})
    token = login["accessToken"]
    if pen:
        call("POST", "/profile/author", {"penName": pen, "bio": bio or "Escrevo histórias.", "audience": "Jovem adulto",
                                         "language": "Português", "bookGenres": list(genres)}, token, ok=(201, 409))
    who = pen or f"{first} (sem nome de autor)"
    print(f"  {'nova' if status == 201 else 'já existia'}: {email}  ->  {who}")
    return {"email": email, "token": token, "id": login["user"]["id"]}


# ---------- livros ----------

def paragraph(block_id, text):
    return {"type": "paragraph", "attrs": {"id": block_id}, "content": [{"type": "text", "text": text}]}


def book(author, title, synopsis, chapters, publish):
    """Cria o livro com os capítulos e publica na Estante. Se o livro já existe, só devolve o que está publicado."""
    _, page = call("GET", "/books?page=0&size=100", token=author["token"])
    existing = next((b for b in page["content"] if b["title"] == title), None)
    if existing:
        _, publication = call("GET", f"/books/{existing['id']}/publication", token=author["token"])
        print(f"  já existia: {title}")
        return existing["id"], publication, False
    _, created = call("POST", "/books", {"title": title, "kind": "ORIGINAL", "synopsis": synopsis, "genre": "FICTION", "ageRating": "12"},
                      author["token"])
    book_id = created["id"]
    ids = []
    for chapter_title, paragraphs in chapters:
        _, chapter = call("POST", f"/books/{book_id}/chapters", {"title": chapter_title}, author["token"])
        doc = {"type": "doc", "attrs": {"schemaVersion": 1},
               "content": [paragraph(block, text) for block, text in paragraphs]}
        request = urllib.request.Request(API + f"/chapters/{chapter['id']}/content",
                                         data=json.dumps({"content": doc}).encode(), method="PUT")
        request.add_header("Content-Type", "application/json")
        request.add_header("Authorization", "Bearer " + author["token"])
        request.add_header("If-Match", f"\"{chapter['version']}\"")
        urllib.request.urlopen(request, timeout=60).read()
        ids.append(chapter["id"])
    # Lançamento em capítulos: "first" publica só os primeiros N
    chosen = ids[:publish.pop("first", len(ids))]
    _, publication = call("PUT", f"/books/{book_id}/publication", {**publish, "chapterIds": chosen}, author["token"])
    print(f"  publicada: {title}  ({len(chosen)} de {len(ids)} capítulos)  /estante/obra/{publication['slug']}")
    return book_id, publication, True


FAROL = [
    ("A guardiã", [
        ("b_farol_1_1", "Ninguém em Vel subia a escada do farol depois do pôr do sol. Ninguém, exceto Ione."),
        ("b_farol_1_2", "Ela contava os degraus em voz baixa, cento e doze, como a avó tinha ensinado, e no último "
                        "acendia a lâmpada de vidro azul que nenhum navio via havia trinta anos."),
        ("b_farol_1_3", "— Ainda acesa, velha amiga? — perguntou ao vento. O vento, como sempre, não respondeu."),
        ("b_farol_1_4", "Mas naquela noite, pela primeira vez, alguma coisa no mar respondeu à luz."),
    ]),
    ("O navio sem nome", [
        ("b_farol_2_1", "O casco surgiu da névoa como um pensamento esquecido: sem bandeira, sem tripulação, sem nome."),
        ("b_farol_2_2", "Ione desceu os cento e doze degraus correndo e chegou à praia com a lanterna tremendo na mão."),
        ("b_farol_2_3", "Na proa, gravada à faca, estava a letra que a avó usava para assinar as cartas: um I com "
                        "uma onda atravessada."),
    ]),
    ("Cartas da avó", [
        ("b_farol_3_1", "A caixa de lata estava debaixo da cama desde o enterro. Ione nunca tivera coragem de abrir."),
        ("b_farol_3_2", "Dentro, quarenta cartas endereçadas a alguém chamado Marinho, todas devolvidas sem abrir."),
        ("b_farol_3_3", "A última dizia apenas: se a luz azul chamar, não deixe a menina subir sozinha."),
    ]),
    ("A tempestade", [
        ("b_farol_4_1", "A tempestade chegou sem aviso, como chegam as notícias ruins em cidades pequenas."),
        ("b_farol_4_2", "Ione subiu mesmo assim. No degrau cento e doze, havia alguém esperando por ela."),
    ]),
]

CARTAS = [
    ("Primeira carta", [
        ("b_cartas_1_1", "Querida Helena, escrevo do quarto que dividimos naquele março em que tudo parecia possível."),
        ("b_cartas_1_2", "A janela ainda emperra. O café da esquina ainda serve aquele bolo de fubá que você dizia "
                         "ser o melhor do mundo, e que era, de fato, apenas razoável."),
        ("b_cartas_1_3", "Não sei se você vai ler isto. Talvez seja por isso que eu consiga escrever."),
    ]),
    ("Segunda carta", [
        ("b_cartas_2_1", "Hoje encontrei sua irmã no mercado. Ela fingiu não me ver, e eu fingi acreditar."),
        ("b_cartas_2_2", "Engraçado como a gente aprende a ser educado com a própria saudade."),
    ]),
    ("Última carta", [
        ("b_cartas_3_1", "Helena, esta é a última. Não porque eu tenha esquecido, mas porque finalmente lembrei de "
                         "como era antes de você, e descobri que também era bom."),
        ("b_cartas_3_2", "Se um dia voltar a março, a janela emperra. Empurre com o ombro."),
    ]),
]

ESTACAO = [
    ("Plataforma 9", [
        ("b_est_1_1", "O último trem para a superfície partia às 23h47, e Teo tinha exatamente quatro minutos."),
        ("b_est_1_2", "Os drones de segurança varriam a plataforma com luz vermelha. Um deles parou sobre ele."),
        ("b_est_1_3", "— Identificação — disse a máquina, com a voz educada de quem não aceita desculpas."),
    ]),
    ("Subterrâneo", [
        ("b_est_2_1", "Debaixo da cidade havia outra cidade, e debaixo dela, dizia-se, a estação que ninguém mapeou."),
        ("b_est_2_2", "Teo desceu pelos trilhos abandonados contando os passos para não contar o medo."),
    ]),
]

SERRA = [
    ("O compadre e a onça", [
        ("b_serra_1_1", "Na serra, todo mundo sabia que o compadre Juca tinha feito um trato com a onça."),
        ("b_serra_1_2", "Ninguém sabia o trato. Mas as galinhas dele nunca sumiam, e as dos outros, sim."),
    ]),
    ("A chuva que esqueceu de parar", [
        ("b_serra_2_1", "Choveu quarenta dias, e no quadragésimo primeiro a chuva pediu desculpas e foi embora."),
        ("b_serra_2_2", "Dona Cida jurou que ouviu. O padre disse que foi o vento. Dona Cida nunca mais foi à missa."),
    ]),
]


def main():
    try:
        urllib.request.urlopen("http://localhost:8090/actuator/health", timeout=5).read()
    except Exception:
        sys.exit("A API local não respondeu em http://localhost:8090. Rode scripts\\iniciar.ps1 antes.")
    psql("insert into identity.invite_codes (id, code, max_uses, note) values (gen_random_uuid(), :'code', 1000, "
         "'Massa de dados da Estante') on conflict (code) do update set expires_at = null;", code=CONVITE)

    # As obras que os testes automáticos (Robot) publicam enchem a vitrine local: passam a "só com o link". Só as de
    # contas de teste (nome.<12 hex>@example.com); nada é apagado e os livros de verdade não são tocados.
    hidden = psql(r"""
        with t as (
          update shelf.works w set visibility = 'unlisted'
            from identity.users u
           where u.id = w.owner_id and w.visibility = 'public'
             and u.email ~ '^[a-z_]+\.[0-9a-f]{12}@example\.com$'
          returning 1)
        select count(*) from t;""")
    print(f"Obras dos testes automáticos tiradas da vitrine: {hidden}")

    print("Contas (senha de todas: %s)" % SENHA)
    lia = account("lia.moraes@example.com", "Luciana", "Andrade", "Lia Moraes",
                  "Escrevo fantasia com faróis, cartas e mar.", ("Fantasia", "Romance"))
    caio = account("caio.brandao@example.com", "Carlos", "Brandão", "Caio Brandão",
                   "Ficção científica e causos do interior.", ("Ficção científica",))
    nina = account("nina.rocha@example.com", "Marina", "Rocha", "Nina Rocha", "Leitora voraz, escritora às vezes.")
    leo = account("leo.leitor@example.com", "Leonardo", "Souza")  # sem nome de autor: aparece como "Leitor"

    print("Obras")
    _, farol, farol_new = book(lia, "O Farol de Vidro",
                               "Uma guardiã de farol descobre que a luz azul que a avó mantinha acesa chamava "
                               "alguém do fundo do mar.", FAROL,
                               {"rating": "12", "warnings": ["death"], "tags": ["fantasia", "mar", "mistério"],
                                "aiUse": "none", "status": "ongoing", "visibility": "public", "first": 3})
    _, cartas, cartas_new = book(lia, "Cartas para Março",
                                 "Três cartas que ninguém respondeu, sobre um amor que acabou e uma janela que "
                                 "emperra.", CARTAS,
                                 {"rating": "14", "warnings": ["strong_language"], "tags": ["romance", "cartas"],
                                  "aiUse": "assisted", "status": "complete", "visibility": "public"})
    _, estacao, estacao_new = book(caio, "A Última Estação",
                                   "Numa cidade subterrânea, um garoto procura a estação que não está em mapa nenhum.",
                                   ESTACAO,
                                   {"rating": "16", "warnings": ["violence"], "tags": ["ficção científica", "distopia"],
                                    "aiUse": "none", "status": "hiatus", "visibility": "public"})
    _, serra, _ = book(caio, "Causos da Serra", "Histórias curtas de uma serra onde a chuva pede desculpas.", SERRA,
                       {"rating": "L", "warnings": [], "tags": ["contos", "humor", "interior"],
                        "aiUse": "none", "status": "ongoing", "visibility": "unlisted"})

    print("Leitores")
    for reader in (nina, leo):
        call("PUT", f"/shelf/authors/{lia['id']}/follow", token=reader["token"])
    call("PUT", f"/shelf/authors/{caio['id']}/follow", token=nina["token"])
    call("PUT", f"/shelf/authors/{lia['id']}/follow", token=caio["token"])
    for reader, slug, number, progress in ((nina, farol["slug"], 3, 0.6), (leo, farol["slug"], 1, 0.3),
                                           (nina, cartas["slug"], 3, 1.0), (leo, estacao["slug"], 2, 0.5)):
        call("PUT", f"/shelf/works/{slug}/progress", {"chapter": number, "progress": progress}, reader["token"],
             ok=(200, 204))
    for reader, slug, numbers in ((nina, farol["slug"], (1, 2, 3)), (leo, farol["slug"], (1,)),
                                  (caio, farol["slug"], (1, 2)), (nina, cartas["slug"], (1, 2, 3)),
                                  (nina, estacao["slug"], (1,)), (lia, estacao["slug"], (1, 2))):
        for number in numbers:
            call("PUT", f"/shelf/works/{slug}/chapters/{number}/like", token=reader["token"], ok=(200, 204))
    print("  seguindo, biblioteca, ponto de leitura e curtidas: ok")

    if farol_new:
        comments = [
            (nina, 1, None, "Que começo! Já quero saber o que respondeu à luz."),
            (leo, 1, "b_farol_1_3", "Essa fala com o vento me pegou."),
            (caio, 1, "b_farol_1_2", "Cento e doze degraus: adorei o detalhe da contagem."),
            (nina, 2, "b_farol_2_3", "A assinatura da avó!!! Arrepiei."),
            (leo, 2, None, "Capítulo curto, mas muito bom. Posta logo o próximo!"),
            (nina, 3, "b_farol_3_3", "Quem é Marinho? Teoria: é o avô que sumiu no mar."),
        ]
        for reader, number, block, text in comments:
            call("POST", f"/shelf/works/{farol['slug']}/chapters/{number}/comments",
                 {"body": text, "blockId": block}, reader["token"])
        # A Lia responde no capítulo 1
        call("POST", f"/shelf/works/{farol['slug']}/chapters/1/comments",
             {"body": "Obrigada, gente! O próximo sai na sexta."}, lia["token"])
        print(f"  {len(comments) + 1} comentários em O Farol de Vidro")
    if cartas_new:
        for reader, number, block, text in ((nina, 1, "b_cartas_1_2", "\"Apenas razoável\" kkkk que delícia de texto."),
                                            (leo, 2, "b_cartas_2_2", "Essa frase vai ficar comigo."),
                                            (nina, 3, None, "Chorei no final. Obrigada por escrever isso.")):
            call("POST", f"/shelf/works/{cartas['slug']}/chapters/{number}/comments",
                 {"body": text, "blockId": block}, reader["token"])
        # Os dois primeiros ficam "antigos" e já vistos pela autora; o último continua novo
        psql("""
            with w as (select id from shelf.works where slug = :'slug')
            update shelf.comments m set created_at = now() - interval '3 days'
              from shelf.chapters c, w
             where c.id = m.chapter_id and c.work_id = w.id and m.block_id is not null;
            update shelf.works set comments_seen_at = now() - interval '1 day' where slug = :'slug';
            """, slug=cartas["slug"])
        print("  3 comentários em Cartas para Março (1 novo)")
    if estacao_new:
        _, spam = call("POST", f"/shelf/works/{estacao['slug']}/chapters/1/comments",
                       {"body": "Sigam meu perfil, sorteio de seguidores!!! link na bio"}, leo["token"])
        call("POST", f"/shelf/works/{estacao['slug']}/chapters/1/comments",
             {"body": "Distopia boa demais. Volta do hiato, por favor!", "blockId": "b_est_1_3"}, nina["token"])
        call("POST", "/shelf/reports", {"targetType": "comment", "targetId": spam["id"], "reason": "spam",
                                        "details": "Propaganda no comentário."}, nina["token"], ok=(200, 201, 204))
        print("  2 comentários em A Última Estação e 1 denúncia de spam (backoffice > Estante)")

    print()
    print("Pronto. Para testar:")
    print("  Vitrine sem conta ..... http://localhost:4200/estante")
    print(f"  Obra .................. http://localhost:4200/estante/obra/{farol['slug']}")
    print(f"  Só com o link ......... http://localhost:4200/estante/obra/{serra['slug']}")
    print("  Autora (comentários) .. entre como lia.moraes@example.com > O Farol de Vidro > Na Estante")
    print("  Leitora ............... nina.rocha@example.com (segue, biblioteca, comentou)")
    print("  Leitor sem nome ....... leo.leitor@example.com (aparece como \"Leitor\")")
    print("  O Farol tem 4 capítulos e só 3 publicados: publique o 4º pela autora para testar o aviso de capítulo novo.")


if __name__ == "__main__":
    main()
