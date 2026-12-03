"""
Vídeo da novela, isolado: o ffmpeg só roda aqui, num contêiner sem rede para fora, sem acesso ao banco nem às
imagens, com o disco só de leitura (menos /tmp), sem privilégios e com memória e processos limitados. Um vídeo com
defeito (o ffmpeg lê arquivos que vieram de fora: o gerador de vídeo) não alcança o resto do Booksmith.

GET  /health    200 com a versão do ffmpeg
POST /frames    corpo: um MP4; devolve {"frames": [JPEG em base64, ...]}: um quadro por segundo (até 12), para a
                moderação da API conferir como confere as imagens
POST /episode   corpo: {"scenes": [{"video": MP4 em base64, "caption": "narração"}, ...]} (até 12 cenas); devolve o
                episódio num MP4 só: vertical 720 x 1280, 24 quadros por segundo, a narração de cada cena em legenda
"""
import base64
import json
import os
import re
import shutil
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_VIDEO = 60 * 1024 * 1024
MAX_EPISODE_BODY = 400 * 1024 * 1024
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


def episode(scenes):
    """
    Junta as cenas num vídeo só, com o som de cada uma (fala e ambiente); a cena sem som entra com silêncio do mesmo
    tamanho, senão o concat de áudio não fecha. A legenda (a narração) só entra se alguma cena tiver texto: o filtro
    de legenda recusa arquivo vazio.
    """
    work = tempfile.mkdtemp(prefix="episode-")
    try:
        inputs, durations, captions, sound = [], [], [], []
        for i, scene in enumerate(scenes):
            name = f"s{i:02d}.mp4"
            with open(f"{work}/{name}", "wb") as f:
                f.write(scene["bytes"])
            length = duration(name, work)
            if length is None:
                return 422, f"unreadable_scene_{i + 1}", None
            inputs += [*INPUT, "-i", name]
            durations.append(length)
            captions.append(scene["caption"])
            sound.append(has_audio(name, work))
        srt = subtitles(captions, durations)
        if srt:
            with open(f"{work}/legenda.srt", "w", encoding="utf-8") as f:
                f.write(srt)
        fit = (f"scale={WIDTH}:{HEIGHT}:force_original_aspect_ratio=decrease,"
               f"pad={WIDTH}:{HEIGHT}:(ow-iw)/2:(oh-ih)/2,fps={FPS},setsar=1,format=yuv420p")
        parts = []
        for i, length in enumerate(durations):
            parts.append(f"[{i}:v]{fit}[v{i}]")
            # O som com o tamanho exato do vídeo da cena (completa com silêncio ou corta o que sobra)
            source = f"[{i}:a]" if sound[i] else f"anullsrc=r={RATE}:cl=stereo,"
            parts.append(f"{source}aresample={RATE},aformat=channel_layouts=stereo,apad,"
                         f"atrim=0:{length:.3f},asetpts=N/SR/TB[a{i}]")
        chain = "".join(f"[v{i}][a{i}]" for i in range(len(scenes)))
        graph = ";".join(parts) + f";{chain}concat=n={len(scenes)}:v=1:a=1[cat][aud]"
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
        with open(f"{work}/episodio.mp4", "rb") as f:
            return 200, f.read(), None
    except subprocess.TimeoutExpired:
        return 504, "timeout", None
    finally:
        shutil.rmtree(work, ignore_errors=True)


def parse_scenes(body):
    """As cenas do pedido; None se o pedido não está no formato combinado."""
    try:
        payload = json.loads(body)
        raw = payload["scenes"]
        if not isinstance(raw, list) or not 1 <= len(raw) <= MAX_SCENES:
            return None
        scenes = []
        for item in raw:
            video = base64.b64decode(item["video"], validate=True)
            caption = item.get("caption") or ""
            if not is_mp4(video) or len(video) > MAX_VIDEO or not isinstance(caption, str):
                return None
            scenes.append({"bytes": video, "caption": caption})
        return scenes
    except (ValueError, KeyError, TypeError):
        return None


class Handler(BaseHTTPRequestHandler):
    server_version = "booksmith-videotools"

    def do_GET(self):
        if self.path != "/health":
            return self.reply(404, "not_found")
        self.send_json(200, {"status": "UP", "ffmpeg": ffmpeg_version()})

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
        if self.path == "/episode":
            if length <= 0 or length > MAX_EPISODE_BODY:
                return self.reply(413, "too_large")
            scenes = parse_scenes(self.rfile.read(length))
            if scenes is None:
                return self.reply(400, "bad_request")
            with EPISODE_SLOT:
                status, payload, log = episode(scenes)
            if status != 200:
                self.log_message("montagem falhou (%s): %s", payload, log or "")
                return self.reply(status, payload)
            self.send_response(200)
            self.send_header("Content-Type", "video/mp4")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            self.wfile.write(payload)
            return None
        return self.reply(404, "not_found")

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
