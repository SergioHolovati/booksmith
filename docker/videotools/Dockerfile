# Vídeo da novela isolado (ffmpeg + Python da própria distribuição): tira quadros para a moderação e monta o
# episódio. Sem rede para fora, disco só de leitura e sem privilégios (ver deploy/compose.prod.yml).
FROM ubuntu:26.04

# APT_REFRESH muda a cada deploy (a data): esta camada não fica velha no cache e pega as correções do Ubuntu
ARG APT_REFRESH=0
# Espelho oficial do Brasil (os pacotes são os mesmos, assinados pela Ubuntu; o apt confere a assinatura): mais perto
# do servidor e funcionou quando o archive.ubuntu.com ficou fora de alcance (30/11/2026)
ARG UBUNTU_MIRROR=http://br.archive.ubuntu.com/ubuntu/
RUN sed -i -e "s|http://archive.ubuntu.com/ubuntu/|$UBUNTU_MIRROR|g" -e "s|http://security.ubuntu.com/ubuntu/|$UBUNTU_MIRROR|g"         /etc/apt/sources.list.d/ubuntu.sources
RUN echo "apt: $APT_REFRESH" && apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg fonts-dejavu-core python3 \
    && rm -rf /var/lib/apt/lists/*

COPY docker/videotools/server.py /app/server.py

RUN useradd --system --uid 10003 videotools
USER videotools
# O disco é só de leitura: o cache de fontes da legenda vai para o /tmp (em memória)
ENV HOME=/tmp XDG_CACHE_HOME=/tmp
EXPOSE 8086
HEALTHCHECK --interval=30s --timeout=10s CMD python3 -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8086/health', timeout=8)"
ENTRYPOINT ["python3", "/app/server.py"]
