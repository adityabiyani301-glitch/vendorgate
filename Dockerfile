# Render uses this file to build and run the app online. You do not need Docker on your computer.

FROM node:24-slim AS website
WORKDIR /app/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-fund --no-audit
COPY frontend/ ./
RUN npm run build

FROM eclipse-temurin:25-jdk AS build
WORKDIR /app/backend
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY backend/src src
COPY --from=website /app/backend/src/main/resources/static src/main/resources/static
# Unpacked, because the app starts faster when Java does not have to look for every library inside one large file.
RUN ./mvnw -B -q package -Dmaven.test.skip=true && java -Djarmode=tools -jar target/vendorgate.jar extract --destination target/app

FROM eclipse-temurin:25-jre AS server
# Drawing PDF pages needs the font libraries, which this small image does not include. The last two fonts are for Hindi and Chinese.
RUN apt-get update && apt-get install -y --no-install-recommends fontconfig fonts-dejavu-core fonts-noto-core fonts-wqy-microhei && rm -rf /var/lib/apt/lists/*
RUN useradd --create-home app
WORKDIR /home/app
COPY --from=build /app/backend/target/app/ ./
# Sized for a free server with 512 MB of memory. On its one processor Java would answer all visitors one after the other. With
# four at a time, a long answer such as a report does not hold up the health check. Render restarts an app that misses it.
# The sweeper setting is for the first minutes after a start. Java would clean its whole memory each time it has compiled some
# more of the program, and everybody has to wait for that. All of the program needs less than half of the room for it.
ENV WORKERS=1
ENV JAVA_TOOL_OPTIONS="-Djdk.virtualThreadScheduler.parallelism=4 -Xmx230m -Xss512k -XX:+UseSerialGC -XX:MaxMetaspaceSize=130m -XX:ReservedCodeCacheSize=48m -XX:SweeperThreshold=100 -XX:TieredStopAtLevel=1 -Djava.awt.headless=true"
# Otherwise memory that is free again can stay spread over many places and count as used.
ENV MALLOC_ARENA_MAX=2

# Starts the app once with an empty database that is thrown away. The app needs less than half the time to start with what
# Java writes down here, and the large downloads are ready. When this goes wrong, the app works without these files.
FROM server AS practice
RUN apt-get update && apt-get install -y --no-install-recommends postgresql curl || true
COPY backend/practice.sh ./
RUN mkdir practised && chown app practised
USER app
RUN bin=$(echo /usr/lib/postgresql/*/bin) \
  && $bin/initdb -D /tmp/db -U postgres -A trust -E UTF8 --locale=C > /dev/null \
  && $bin/pg_ctl -D /tmp/db -o "-k /tmp" -l /tmp/db.log -w start \
  && DATABASE_URL="jdbc:postgresql://127.0.0.1:5432/postgres?user=postgres" timeout 900 sh practice.sh practised \
  || echo "The start was not practised, so it will take longer"

FROM server
COPY --from=practice --chown=app /home/app/practised/ practised/
USER app
EXPOSE 8080
CMD ["sh", "-c", "exec java $([ -s practised/app.aot ] && echo -XX:AOTCache=practised/app.aot) -jar vendorgate.jar"]
