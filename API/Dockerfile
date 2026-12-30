FROM gradle:8.14-jdk21 AS builder

WORKDIR /src
COPY build.gradle.kts .
# Generate a standalone settings file so `docker build ./API` works without the Android repo.
RUN printf 'dependencyResolutionManagement { repositories { mavenCentral() } }\nrootProject.name = "API"\n' > settings.gradle.kts
COPY src ./src
RUN gradle installDist --no-daemon

FROM eclipse-temurin:21-jre-jammy

RUN apt-get update && apt-get install -y --no-install-recommends \
    curl \
    ca-certificates \
    patch \
    && rm -rf /var/lib/apt/lists/*

# Install arduino-cli and CH55xDuino core before copying app artifacts for Docker layer caching.
RUN curl -fsSL https://raw.githubusercontent.com/arduino/arduino-cli/master/install.sh | BINDIR=/usr/local/bin sh && \
    arduino-cli config init && \
    arduino-cli core update-index --additional-urls https://raw.githubusercontent.com/DeqingSun/ch55xduino/refs/heads/ch55xduino/package_ch55xduino_mcs51_index.json && \
    arduino-cli core install CH55xDuino:mcs51@0.0.26 --additional-urls https://raw.githubusercontent.com/DeqingSun/ch55xduino/refs/heads/ch55xduino/package_ch55xduino_mcs51_index.json

# Apply custom USB product name ("idan's DevBoard") and 0x2C00 bootloader reset patch once at build time.
COPY ch552.patch /tmp/ch552.patch
RUN patch -d /root/.arduino15/packages/CH55xDuino/hardware/mcs51/0.0.26/cores/ch55xduino -p0 < /tmp/ch552.patch && rm /tmp/ch552.patch

WORKDIR /app
COPY --from=builder /src/build/install/API/lib ./lib

EXPOSE 8000

ENV ARDUINO_CLI_PATH=/usr/local/bin/arduino-cli
ENV COMPILATION_TIMEOUT_SECONDS=30
ENV MAX_CONCURRENT_COMPILES=2

CMD ["java", "-Xmx192m", "-cp", "/app/lib/*", "com.boardy.api.Main"]
