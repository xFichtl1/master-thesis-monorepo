# syntax=docker/dockerfile:1.20
#
# Base CI image for Forgejo Actions
#   - Debian 13 (trixie)
#   - SDKMAN!
#   - Temurin JDK 11, 17, 21 and 25
#   - JDK 25 as default
#   - Node.js 24 (+ npm/npx/corepack)
#   - uv (Astral) Python package manager
#   - Maven 3.9
#   - Gradle 9 (switchable to 8 via build arg)
#
# Build:
#   docker build -t forgejo-ci-base:latest .
#
# Use in .forgejo/workflows/*.yaml:
#   jobs:
#     build:
#       runs-on: docker
#       container:
#         image: forgejo-ci-base:latest

# ---------------------------------------------------------------------------
# Pinned Versions
# ---------------------------------------------------------------------------
ARG DEBIAN_TAG=trixie-slim
ARG NODE_TAG=24-trixie-slim
ARG UV_TAG=latest
ARG MAVEN_TAG=3.9-eclipse-temurin-17

# Gradle 9 by default. For Gradle 8: --build-arg GRADLE_TAG=8-jdk17
ARG GRADLE_TAG=9-jdk17

# JDK versions installed through SDKMAN!
ARG JAVA_11_VERSION=11.0.32+1.1-tem
ARG JAVA_17_VERSION=17.0.20-tem
ARG JAVA_21_VERSION=21.0.12+1.1-tem
ARG JAVA_25_VERSION=25.0.4-tem

# ---------------------------------------------------------------------------
# Tool source stages (only used as COPY --from sources)
# ---------------------------------------------------------------------------
FROM node:${NODE_TAG} AS node
FROM ghcr.io/astral-sh/uv:${UV_TAG} AS uv
FROM maven:${MAVEN_TAG} AS maven
FROM gradle:${GRADLE_TAG} AS gradle

# ---------------------------------------------------------------------------
# Final image
# ---------------------------------------------------------------------------
FROM debian:${DEBIAN_TAG}

LABEL org.opencontainers.image.title="forgejo-ci-base" \
      org.opencontainers.image.description="Debian 13 CI base image with SDKMAN, Temurin JDKs 11/17/21/25, Node 24 and uv" \
      org.opencontainers.image.base.name="docker.io/library/debian:trixie-slim"

ENV DEBIAN_FRONTEND=noninteractive \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8 \
    TZ=Europe/Vienna

# --- base OS tooling ---------------------------------------------------------
# git + bash + node are what the Forgejo runner itself needs. The rest is the
# usual CI plumbing (archives, TLS roots, ssh for private repos, jq for glue).
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        bash \
        bc \
        bzip2 \
        ca-certificates \
        curl \
        file \
        git \
        git-lfs \
        gnupg \
        jq \
        less \
        locales \
        make \
        openssh-client \
        procps \
        ripgrep \
        rsync \
        tar \
        tzdata \
        unzip \
        wget \
        xz-utils \
        zip \
        zstd \
    && git lfs install --system \
    && apt-get clean \
    && rm -rf /var/lib/apt/lists/*

# --- Setting locales ---------------------------------------------------------
RUN sed -i 's/^# *en_US.UTF-8 UTF-8/en_US.UTF-8 UTF-8/' /etc/locale.gen \
    && locale-gen en_US.UTF-8

ENV LANG=en_US.UTF-8
ENV LC_ALL=en_US.UTF-8

# SDKMAN! requires Bash, and pipefail makes the installer pipeline fail when
# the curl request itself fails.
SHELL ["/bin/bash", "-o", "pipefail", "-c"]

# --- SDKMAN! + JDKs ----------------------------------------------------------
# SDKMAN! CI mode:
#   - sdkman_auto_answer=true
#   - sdkman_colour_enable=false
#   - sdkman_selfupdate_feature=false
#
# rcupdate=false prevents SDKMAN! from modifying shell startup files.
ENV SDKMAN_DIR=/opt/sdkman

ARG JAVA_11_VERSION
ARG JAVA_17_VERSION
ARG JAVA_21_VERSION
ARG JAVA_25_VERSION

RUN curl -fsSL "https://get.sdkman.io?ci=true&rcupdate=false" | bash \
    && source "${SDKMAN_DIR}/bin/sdkman-init.sh" \
    && sdk install java "${JAVA_11_VERSION}" \
    && sdk install java "${JAVA_17_VERSION}" \
    && sdk install java "${JAVA_21_VERSION}" \
    && sdk install java "${JAVA_25_VERSION}" \
    && sdk default java "${JAVA_17_VERSION}"

RUN ln -s "${SDKMAN_DIR}/candidates/java/${JAVA_11_VERSION}" /opt/java-11 \
    && ln -s "${SDKMAN_DIR}/candidates/java/${JAVA_17_VERSION}" /opt/java-17 \
    && ln -s "${SDKMAN_DIR}/candidates/java/${JAVA_21_VERSION}" /opt/java-21 \
    && ln -s "${SDKMAN_DIR}/candidates/java/${JAVA_25_VERSION}" /opt/java-25

ENV JAVA_HOME="/opt/java-17"
ENV PATH="${JAVA_HOME}/bin:${PATH}"

# Verify all four installations and the selected default.
RUN source "${SDKMAN_DIR}/bin/sdkman-init.sh" \
    && sdk current java \
    && "${SDKMAN_DIR}/candidates/java/${JAVA_11_VERSION}/bin/java" -version \
    && "${SDKMAN_DIR}/candidates/java/${JAVA_17_VERSION}/bin/java" -version \
    && "${SDKMAN_DIR}/candidates/java/${JAVA_21_VERSION}/bin/java" -version \
    && "${SDKMAN_DIR}/candidates/java/${JAVA_25_VERSION}/bin/java" -version \
    && java -version \
    && javac -version

# --- Maven 3.9 ---------------------------------------------------------------
# Only the distribution is copied. The JDK of the Maven image is discarded.
COPY --from=maven /usr/share/maven /usr/share/maven

ENV MAVEN_HOME=/usr/share/maven \
    MAVEN_CONFIG=/root/.m2
ENV PATH="${MAVEN_HOME}/bin:${PATH}"

# --- Gradle (9 by default, 8 via GRADLE_TAG) ---------------------------------
COPY --from=gradle /opt/gradle /opt/gradle

ENV GRADLE_HOME=/opt/gradle \
    GRADLE_USER_HOME=/root/.gradle
ENV PATH="${GRADLE_HOME}/bin:${PATH}"

# --- Node.js 24 --------------------------------------------------------------
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/include/node /usr/local/include/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules

RUN ln -sf ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
    && ln -sf ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx \
    && if [ -f /usr/local/lib/node_modules/corepack/dist/corepack.js ]; then \
         ln -sf ../lib/node_modules/corepack/dist/corepack.js /usr/local/bin/corepack; \
       fi

ENV NODE_PATH=/usr/local/lib/node_modules \
    npm_config_cache=/tmp/.npm

# --- uv / uvx ---------------------------------------------------------------
COPY --from=uv /uv /uvx /usr/local/bin/

# uv manage its own CPython builds so no system python is required.
ENV UV_LINK_MODE=copy \
    UV_PYTHON_INSTALL_DIR=/opt/uv/python \
    UV_PYTHON_PREFERENCE=only-managed \
    UV_TOOL_DIR=/opt/uv/tools \
    UV_TOOL_BIN_DIR=/usr/local/bin

# bake Python into the image so jobs don't download one every run.
RUN uv python install 3.14 && uv python list --only-installed

# --- sanity check ------------------------------------------------------------
RUN java -version \
    && javac -version \
    && mvn --version \
    && gradle --version \
    && node --version \
    && npm --version \
    && uv --version \
    && uvx --version \
    && git --version

# --- install BabelRTS --------------------------------------------------------
COPY master-thesis-BabelRTS /tools/babelrts

WORKDIR /tools/babelrts

RUN uv tool install . && uv tool update-shell

# Runs BabelRTS and writes the unselected tests as surefire/Gradle exclusions (see the script).
COPY --chmod=755 babelrts-select.sh /usr/local/bin/babelrts-select
COPY babelrts-exclude.init.gradle /usr/local/share/babelrts/exclude.init.gradle

# --- install collect-results -------------------------------------------------
COPY --from=collect-results . /tools/collect-results

WORKDIR /tools/collect-results

RUN uv tool install . && uv tool update-shell

# --- install hyrts-next --------------------------------------------
COPY --from=hyrts-next . /tools/hyrts-next

RUN --mount=type=cache,target=/root/.m2/repository \
    mkdir -p /tools/hyrts-repository \
    && mvn -f /tools/hyrts-next/pom.xml \
        clean deploy \
        -DskipTests \
        -B \
        -ntp \
        -DaltDeploymentRepository=hyrts-local::file:///tools/hyrts-repository \
    && gradle -p /tools/hyrts-next/hyrts-gradle-plugin \
        publishToMavenLocal \
        --no-daemon \
    && cp -a /root/.m2/repository/org/hyrts/next/. /tools/hyrts-repository/org/hyrts/next/ \
    && rm -rf /tools/hyrts-next

# The workflows use HyRTS without touching the project's build files (see each file):
# hyrts-select runs the select command and writes per-module surefire exclusions, the Maven
# settings resolve the hyrts: plugin prefix, and the init script applies HyRTS to a Gradle build.
COPY --chmod=755 hyrts-select.sh /usr/local/bin/hyrts-select
COPY hyrts-settings.xml /usr/local/share/hyrts/settings.xml
COPY hyrts.init.gradle /usr/local/share/hyrts/hyrts.init.gradle

# --- install the llm-rts selector -------------------------------------------
# workspace packages are editable installs, so `llm-rts` finds harness/config and the prompts inside /tools/llm-rts

COPY --from=llm-harness . /tools/llm-rts

WORKDIR /tools/llm-rts

RUN uv python install "$(cat .python-version)" \
    && uv sync --all-packages --frozen --no-dev \
    && rm -rf /root/.cache/uv

ENV PATH="/tools/llm-rts/.venv/bin:${PATH}"

# tiktoken downloads its encoding on first use (requests.get without a timeout), so we precache it
ENV TIKTOKEN_CACHE_DIR=/opt/tiktoken
RUN python -c 'import tiktoken; tiktoken.get_encoding("o200k_base")' \
    && chmod -R a+rX /opt/tiktoken

# Runs `llm-rts select` and writes the unselected inventory tests as surefire/Gradle exclusions.
COPY --chmod=755 llm-rts-select.sh /usr/local/bin/llm-rts-select
COPY llm-rts-exclude.init.gradle /usr/local/share/llm-rts/exclude.init.gradle

# Built workspace shared by the RTS workflows of one commit (see the script)
COPY --chmod=755 rts-build-cache.sh /usr/local/bin/rts-build-cache

# --- sanity check ------------------------------------------------------------
RUN babelrts --help \
    && collect-results --help \
    && llm-rts select --help

# --- additional libraries needed by the tested projects ----------------------
RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        xvfb \
        xauth \
        libapr1 \
        libx11-6 \
        libxext6 \
        libxrender1 \
        libxtst6 \
        libxi6 \
        libxinerama1 \
        libxrandr2 \
        libfontconfig1 \
        libfreetype6 \
        libgl1 \
        fonts-dejavu-core \
    && apt-get clean \
    && rm -rf /var/lib/apt/lists/*

# --- unprivileged CI user ----------------------------------------------------
ARG CI_UID=1000
ARG CI_GID=1000

RUN groupadd --gid "${CI_GID}" ci \
    && useradd \
        --uid "${CI_UID}" \
        --gid "${CI_GID}" \
        --create-home \
        --shell /bin/bash \
        ci \
    && mkdir -p \
        /workspace \
        /home/ci/.m2/repository \
        /home/ci/.gradle \
        /home/ci/.npm \
        /home/ci/.cache \
    && chown -R ci:ci /workspace /home/ci \
    && chmod -R a+rX /opt/sdkman

USER ci

ENV HOME=/home/ci \
    MAVEN_CONFIG=/home/ci/.m2 \
    GRADLE_USER_HOME=/home/ci/.gradle \
    npm_config_cache=/home/ci/.npm

WORKDIR /workspace

CMD ["/bin/bash"]
