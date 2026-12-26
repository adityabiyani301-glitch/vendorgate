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
RUN ./mvnw -B -q package -Dmaven.test.skip=true

FROM eclipse-temurin:25-jre
# Drawing PDF pages needs the font libraries, which this small image does not include. The last two fonts are for Hindi and Chinese.
RUN apt-get update && apt-get install -y --no-install-recommends fontconfig fonts-dejavu-core fonts-noto-core fonts-wqy-microhei && rm -rf /var/lib/apt/lists/*
RUN useradd --create-home app
USER app
WORKDIR /home/app
COPY --from=build /app/backend/target/vendorgate.jar app.jar
# Sized for a free server with 512 MB of memory.
ENV WORKERS=1
ENV JAVA_TOOL_OPTIONS="-Xmx230m -Xss512k -XX:+UseSerialGC -XX:MaxMetaspaceSize=130m -XX:ReservedCodeCacheSize=48m -XX:TieredStopAtLevel=1 -Djava.awt.headless=true"
EXPOSE 8080
CMD ["java", "-jar", "app.jar"]
