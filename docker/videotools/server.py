"""
Vídeo da novela, isolado: o ffmpeg só roda aqui, num contêiner sem rede para fora, sem acesso ao banco nem às
imagens, com o disco só de leitura (menos /tmp), sem privilégios e com memória e processos limitados. Um vídeo com
defeito (o ffmpeg lê arquivos que vieram de fora: o gerador de vídeo) não alcança o resto do Booksmith.

GET  /health    200 com a versão do ffmpeg
POST /frames    corpo: um MP4; devolve {"frames": [JPEG em base64, ...]}: um quadro por segundo (até 12), para a
                moderação da API conferir como confere as imagens
POST /last-frame corpo: um MP4; devolve {"frame": JPEG em base64}: o último quadro (até 720 de largura), que vai
                como referência de continuidade para a cena seguinte

A montagem do filme vai em partes, sempre em arquivo (nada de dezenas de MB na memória, nem aqui nem na API):
POST   /films                 abre uma montagem; devolve {"id": "..."}
PUT    /films/<id>/scenes/<n> corpo: o MP4 da cena n (0 a 11), gravado direto no disco em pedaços
POST   /films/<id>/render     corpo: {"captions": ["narração da cena 0", ...], "finish": "cinema"|"soft"|"none"};
                              monta o filme (vertical 720 x 1280, 24 quadros por segundo, a narração de cada cena em
                              legenda) e devolve {"size": bytes}. O acabamento (finish) iguala a cor e o volume das
                              cenas, trata a cor (cinema: contraste, vinheta e granulação de película; soft: só um
                              contraste leve, para animação) e fecha com um fade; none = as cenas como vieram
GET    /films/<id>            o filme pronto, em pedaços
DELETE /films/<id>            apaga a montagem (a API sempre chama no fim; a que ficar para trás some sozinha)
"""
import base64
import json
import os
import re
import shutil
import subprocess
import tempfile
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_VIDEO = 60 * 1024 * 1024
MAX_RENDER_BODY = 64 * 1024
CHUNK = 1024 * 1024
# Montagens abertas ao mesmo tempo (a API manda uma por vez; a segunda é folga para uma que ficou para trás)
MAX_FILMS = 2
# Montagem esquecida (a API caiu no meio) some depois disto
FILM_TTL = 30 * 60
MAX_SCENES = 12
MAX_FRAMES = 12
MAX_CAPTION = 200
TIMEOUT = int(os.environ.get("VIDEOTOOLS_TIMEOUT", "240"))
WIDTH, HEIGHT, FPS = 720, 1280, 24
# Som do filme: 48 kHz estéreo (o que o AAC e os players esperam)
RATE = 48000
# Só arquivos locais e só MP4/MOV: o ffmpeg não abre rede nem outros formatos que um arquivo diga ser
INPUT = ["-protocol_whitelist", "file", "-f", "mp4"]
# Uma montagem por vez e até duas extrações de quadros (o contêiner tem pouca CPU)
EPISODE_SLOT = threading.Semaphore(1)
FRAME_SLOTS = threading.Semaphore(2)
# A legenda vai para o libass: chaves abrem comandos de estilo e não podem vir do texto do autor
NOT_TEXT = re.compile(r"[{}\\\x00-\x08\x0b-\x1f]")


def ffmpeg_version():
    out = subprocess.run(["ffmpeg", "-version"], capture_output=True, text=True, timeout=20).stdout
    return out.split("\n", 1)[0].strip()


def is_mp4(data):
    return len(data) > 8 and data[4:8] == b"ftyp"


def run(args, cwd):
    result = subprocess.run(args, capture_output=True, timeout=TIMEOUT, cwd=cwd)
    return result.returncode, (result.stdout + result.stderr).decode("utf-8", "replace")[-2000:]


def duration(path, cwd):
    result = subprocess.run(["ffprobe", "-v", "error", *INPUT, "-i", path, "-show_entries", "format=duration",
                             "-of", "default=nw=1:nk=1"], capture_output=True, text=True, timeout=30, cwd=cwd)
    try:
        return max(0.1, float(result.stdout.strip()))
    except ValueError:
        return None


def has_audio(path, cwd):
    """A cena tem trilha de som (o Seedance gera fala e som; o Kling e o vídeo de teste, não)."""
    result = subprocess.run(["ffprobe", "-v", "error", *INPUT, "-i", path, "-select_streams", "a",
                             "-show_entries", "stream=index", "-of", "csv=p=0"],
                            capture_output=True, text=True, timeout=30, cwd=cwd)
    return bool(result.stdout.strip())


def frames(video):
    work = tempfile.mkdtemp(prefix="frames-")
    try:
        with open(f"{work}/in.mp4", "wb") as f:
            f.write(video)
        code, log = run(["ffmpeg", "-nostdin", "-v", "error", *INPUT, "-i", "in.mp4",
                         "-vf", "fps=1,scale=512:-2", "-frames:v", str(MAX_FRAMES), "-q:v", "3", "f%02d.jpg"], work)
        names = sorted(n for n in os.listdir(work) if n.endswith(".jpg"))
        if code != 0 or not names:
            return 422, "unreadable", log
        out = []
        for name in names:
            with open(f"{work}/{name}", "rb") as f:
                out.append(base64.b64encode(f.read()).decode("ascii"))
        return 200, {"frames": out}, None
    except subprocess.TimeoutExpired:
        return 504, "timeout", None
    finally:
        shutil.rmtree(work, ignore_errors=True)


def last_frame(video):
    """O último quadro do vídeo, em JPEG. Pula para perto do fim; se o vídeo é curto demais para isso, lê tudo e fica
    com o último quadro que escreveu."""
    work = tempfile.mkdtemp(prefix="last-")
    try:
        with open(f"{work}/in.mp4", "wb") as f:
            f.write(video)
        scale = "scale='min(720,iw)':-2"
        code, log = run(["ffmpeg", "-nostdin", "-v", "error", "-sseof", "-0.3", *INPUT, "-i", "in.mp4",
                         "-vf", scale, "-frames:v", "1", "-q:v", "2", "last.jpg"], work)
        if code != 0 or not os.path.exists(f"{work}/last.jpg"):
            code, log = run(["ffmpeg", "-nostdin", "-v", "error", *INPUT, "-i", "in.mp4", "-vf", scale,
                             "-update", "1", "-q:v", "2", "last.jpg"], work)
        if code != 0 or not os.path.exists(f"{work}/last.jpg"):
            return 422, "unreadable", log
        with open(f"{work}/last.jpg", "rb") as f:
            return 200, {"frame": base64.b64encode(f.read()).decode("ascii")}, None
    except subprocess.TimeoutExpired:
        return 504, "timeout", None
    finally:
        shutil.rmtree(work, ignore_errors=True)


FINISHES = ("cinema", "soft", "none")
# Cinema: contraste em S suave, sombras levemente frias e altas luzes quentes, vinheta discreta e granulação de
# película que muda a cada quadro (parada, ela parece sujeira na tela)
CINEMA_GRADE = ("curves=all='0/0.03 0.25/0.22 0.75/0.79 1/0.97',"
                "colorbalance=rs=-0.03:gs=-0.01:bs=0.03:rh=0.03:gh=0.01:bh=-0.03,"
                "vignette=angle=PI/6,noise=alls=5:allf=t")
# Animação: só um contraste leve; granulação e vinheta sujam o traço
SOFT_GRADE = "eq=contrast=1.04:saturation=1.03"
# Quanto a correção de cada cena pode mexer: o bastante para igualar, pouco para não estragar uma cena escura de
# propósito
MAX_BRIGHTNESS = 0.06
MIN_SATURATION, MAX_SATURATION = 0.85, 1.2
END_FADE = 0.7


def measure(name, cwd):
    """O brilho (luma) e a saturação médios da cena, de 0 a 255, numa amostra pequena (2 quadros por segundo em 160
    de largura); None se o ffmpeg não mediu."""
    stats = f"{name}.stats"
    code, _ = run(["ffmpeg", "-nostdin", "-v", "error", *INPUT, "-i", name, "-vf",
                   f"fps=2,scale=160:-2,signalstats,metadata=mode=print:file={stats}", "-f", "null", "-"], cwd)
    luma, sat = [], []
    try:
        with open(os.path.join(cwd, stats), encoding="utf-8") as f:
            for line in f:
                if "lavfi.signalstats.YAVG=" in line:
                    luma.append(float(line.rsplit("=", 1)[1]))
                elif "lavfi.signalstats.SATAVG=" in line:
                    sat.append(float(line.rsplit("=", 1)[1]))
    except (OSError, ValueError):
        return None
    if code != 0 or not luma or not sat:
        return None
    return sum(luma) / len(luma), sum(sat) / len(sat)


def median(values):
    ordered = sorted(values)
    mid = len(ordered) // 2
    return ordered[mid] if len(ordered) % 2 else (ordered[mid - 1] + ordered[mid]) / 2


def matching(measures):
    """O ajuste de cada cena para a cor do episódio: o brilho e a saturação puxados para a mediana das cenas, dentro
    dos limites. Cena sem medida fica como veio."""
    known = [m for m in measures if m]
    if len(known) < 2:
        return ["" for _ in measures]
    target_luma = median([m[0] for m in known])
    target_sat = median([m[1] for m in known])
    out = []
    for m in measures:
        if not m:
            out.append("")
            continue
        brightness = max(-MAX_BRIGHTNESS, min(MAX_BRIGHTNESS, (target_luma - m[0]) / 255))
        saturation = 1.0 if m[1] < 1 else max(MIN_SATURATION, min(MAX_SATURATION, target_sat / m[1]))
        if abs(brightness) < 0.005 and abs(saturation - 1) < 0.02:
            out.append("")
        else:
            out.append(f",eq=brightness={brightness:.3f}:saturation={saturation:.3f}")
    return out


def timestamp(seconds):
    ms = int(round(seconds * 1000))
    return f"{ms // 3600000:02d}:{ms // 60000 % 60:02d}:{ms // 1000 % 60:02d},{ms % 1000:03d}"


def subtitles(captions, durations):
    """SRT com a narração de cada cena no tempo dela (a cena sem narração fica sem legenda)."""
    lines, start, n = [], 0.0, 1
    for caption, length in zip(captions, durations):
        text = NOT_TEXT.sub("", caption or "").strip()[:MAX_CAPTION]
        if text:
            lines.append(f"{n}\n{timestamp(start + 0.15)} --> {timestamp(start + length - 0.15)}\n{text}\n")
            n += 1
        start += length
    return "\n".join(lines)


def episode(work, captions, finish="none"):
    """
    Junta as cenas num vídeo só, com o som de cada uma (fala e ambiente); a cena sem som entra com silêncio do mesmo
    tamanho, senão o concat de áudio não fecha. A legenda (a narração) só entra se alguma cena tiver texto: o filtro
    de legenda recusa arquivo vazio.
    """
    try:
        inputs, durations, sound = [], [], []
        for i in range(len(captions)):
            name = f"s{i:02d}.mp4"
            if not os.path.exists(f"{work}/{name}"):
                return 400, f"missing_scene_{i + 1}", None
            length = duration(name, work)
            if length is None:
                return 422, f"unreadable_scene_{i + 1}", None
            inputs += [*INPUT, "-i", name]
            durations.append(length)
            sound.append(has_audio(name, work))
        finishing = finish in ("cinema", "soft")
        fixes = matching([measure(f"s{i:02d}.mp4", work) for i in range(len(captions))]) if finishing \
            else ["" for _ in captions]
        srt = subtitles(captions, durations)
        if srt:
            with open(f"{work}/legenda.srt", "w", encoding="utf-8") as f:
                f.write(srt)
        fit = (f"scale={WIDTH}:{HEIGHT}:force_original_aspect_ratio=decrease,"
               f"pad={WIDTH}:{HEIGHT}:(ow-iw)/2:(oh-ih)/2,fps={FPS},setsar=1,format=yuv420p")
        parts = []
        for i, length in enumerate(durations):
            parts.append(f"[{i}:v]{fit}{fixes[i]}[v{i}]")
            # O som com o tamanho exato do vídeo da cena (completa com silêncio ou corta o que sobra). Com acabamento,
            # o volume de cada cena vai ao mesmo nível (as cenas vêm do gerador cada uma num volume) e o começo e o
            # fim de cada uma ganham um fade curtíssimo, para o corte não estalar
            source = f"[{i}:a]" if sound[i] else f"anullsrc=r={RATE}:cl=stereo,"
            level = f"loudnorm=I=-16:TP=-1.5:LRA=11,aresample={RATE}," if finishing and sound[i] else ""
            edges = (f",afade=t=in:d=0.03,afade=t=out:st={max(0.0, length - 0.05):.3f}:d=0.05"
                     if finishing else "")
            parts.append(f"{source}aresample={RATE},aformat=channel_layouts=stereo,{level}apad,"
                         f"atrim=0:{length:.3f},asetpts=N/SR/TB{edges}[a{i}]")
        chain = "".join(f"[v{i}][a{i}]" for i in range(len(captions)))
        graph = ";".join(parts) + f";{chain}concat=n={len(captions)}:v=1:a=1[cat0][aud0]"
        total = sum(durations)
        if finishing:
            # O tratamento de cor vai no filme inteiro (antes da legenda, que fica limpa) e o fim escurece
            grade = CINEMA_GRADE if finish == "cinema" else SOFT_GRADE
            fade_at = max(0.0, total - END_FADE)
            graph += (f";[cat0]{grade},fade=t=out:st={fade_at:.3f}:d={END_FADE}[cat]"
                      f";[aud0]afade=t=out:st={fade_at:.3f}:d={END_FADE}[aud]")
        else:
            graph += ";[cat0]null[cat];[aud0]anull[aud]"
        if srt:
            style = ("FontName=DejaVu Sans,FontSize=11,Bold=1,Outline=2,Shadow=0,MarginV=70,Alignment=2,"
                     "MarginL=30,MarginR=30")
            graph += f";[cat]subtitles=legenda.srt:force_style='{style}'[out]"
        else:
            graph += ";[cat]null[out]"
        code, log = run(["ffmpeg", "-nostdin", "-v", "error", *inputs, "-filter_complex", graph, "-map", "[out]",
                         "-map", "[aud]", "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p",
                         "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "-threads", "2", "episodio.mp4"],
                        work)
        if code != 0 or not os.path.exists(f"{work}/episodio.mp4"):
            print(f"ffmpeg falhou ao montar o episódio: {log}", flush=True)
            return 500, "ffmpeg_failed", log
        return 200, {"size": os.path.getsize(f"{work}/episodio.mp4")}, None
    except subprocess.TimeoutExpired:
        return 504, "timeout", None


def film_dir(film_id):
    return os.path.join(tempfile.gettempdir(), f"film-{film_id}")


def open_film():
    """Uma montagem nova; None se já há montagens demais abertas (as esquecidas são apagadas antes de contar)."""
    root = tempfile.gettempdir()
    open_now = []
    for name in os.listdir(root):
        path = os.path.join(root, name)
        if name.startswith("film-") and os.path.isdir(path):
            if time.time() - os.path.getmtime(path) > FILM_TTL:
                shutil.rmtree(path, ignore_errors=True)
            else:
                open_now.append(name)
    if len(open_now) >= MAX_FILMS:
        return None
    film_id = uuid.uuid4().hex
    os.mkdir(film_dir(film_id))
    return film_id


def save_scene(rfile, length, path):
    """Grava o corpo em pedaços; False se não é MP4 (os 8 primeiros bytes) ou o corpo veio menor que o anunciado."""
    first = rfile.read(min(length, CHUNK))
    if not is_mp4(first):
        return False
    left = length - len(first)
    with open(path, "wb") as f:
        f.write(first)
        while left > 0:
            part = rfile.read(min(left, CHUNK))
            if not part:
                return False
            f.write(part)
            left -= len(part)
    return True


def parse_render(body):
    """As narrações e o acabamento do pedido de montagem; (None, None) se o pedido não está no formato combinado.
    Sem acabamento no pedido: none (o de antes)."""
    try:
        request = json.loads(body)
        captions = request["captions"]
        finish = request.get("finish", "none")
        if not isinstance(captions, list) or not 1 <= len(captions) <= MAX_SCENES:
            return None, None
        if not all(isinstance(c, str) for c in captions) or finish not in FINISHES:
            return None, None
        return captions, finish
    except (ValueError, KeyError, TypeError, AttributeError):
        return None, None


class Handler(BaseHTTPRequestHandler):
    server_version = "booksmith-videotools"

    def do_GET(self):
        if self.path == "/health":
            return self.send_json(200, {"status": "UP", "ffmpeg": ffmpeg_version()})
        film_id, rest = self.film_path()
        result = film_id and not rest and os.path.join(film_dir(film_id), "episodio.mp4")
        if not result or not os.path.exists(result):
            return self.reply(404, "not_found")
        self.send_response(200)
        self.send_header("Content-Type", "video/mp4")
        self.send_header("Content-Length", str(os.path.getsize(result)))
        self.end_headers()
        with open(result, "rb") as f:
            shutil.copyfileobj(f, self.wfile, CHUNK)
        return None

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        if self.path == "/frames":
            if length <= 0 or length > MAX_VIDEO:
                return self.reply(413, "too_large")
            video = self.rfile.read(length)
            if not is_mp4(video):
                return self.reply(400, "not_mp4")
            with FRAME_SLOTS:
                status, payload, log = frames(video)
            if status != 200:
                self.log_message("quadros falharam (%s): %s", payload, log or "")
                return self.reply(status, payload)
            return self.send_json(200, payload)
        if self.path == "/last-frame":
            if length <= 0 or length > MAX_VIDEO:
                return self.reply(413, "too_large")
            video = self.rfile.read(length)
            if not is_mp4(video):
                return self.reply(400, "not_mp4")
            with FRAME_SLOTS:
                status, payload, log = last_frame(video)
            if status != 200:
                self.log_message("último quadro falhou (%s): %s", payload, log or "")
                return self.reply(status, payload)
            return self.send_json(200, payload)
        if self.path == "/films":
            film_id = open_film()
            if film_id is None:
                return self.reply(429, "busy")
            return self.send_json(200, {"id": film_id})
        film_id, rest = self.film_path()
        if film_id and rest == "render":
            if length <= 0 or length > MAX_RENDER_BODY:
                return self.reply(413, "too_large")
            captions, finish = parse_render(self.rfile.read(length))
            if captions is None:
                return self.reply(400, "bad_request")
            with EPISODE_SLOT:
                status, payload, log = episode(film_dir(film_id), captions, finish)
            if status != 200:
                self.log_message("montagem falhou (%s): %s", payload, log or "")
                return self.reply(status, payload)
            return self.send_json(200, payload)
        return self.reply(404, "not_found")

    def do_PUT(self):
        film_id, rest = self.film_path()
        match = re.fullmatch(r"scenes/(\d{1,2})", rest or "")
        if not film_id or not match or int(match.group(1)) >= MAX_SCENES:
            return self.reply(404, "not_found")
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > MAX_VIDEO:
            return self.reply(413, "too_large")
        path = os.path.join(film_dir(film_id), f"s{int(match.group(1)):02d}.mp4")
        if not save_scene(self.rfile, length, path):
            if os.path.exists(path):
                os.remove(path)
            return self.reply(400, "not_mp4")
        return self.send_json(200, {"ok": True})

    def do_DELETE(self):
        film_id, rest = self.film_path()
        if not film_id or rest:
            return self.reply(404, "not_found")
        shutil.rmtree(film_dir(film_id), ignore_errors=True)
        return self.send_json(200, {"ok": True})

    def film_path(self):
        """(id, resto) de /films/<id>[/resto], só se a montagem existe; (None, None) senão."""
        match = re.fullmatch(r"/films/([0-9a-f]{32})(?:/(.+))?", self.path)
        if not match or not os.path.isdir(film_dir(match.group(1))):
            return None, None
        return match.group(1), match.group(2) or ""

    def send_json(self, status, payload):
        body = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def reply(self, status, code):
        self.send_json(status, {"error": code})


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8086"))
    print(f"videotools no ar na porta {port} ({ffmpeg_version()})", flush=True)
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
