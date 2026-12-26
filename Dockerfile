# Stage 1: build with Maven + JDK 21 (matches <java.version>21</java.version> in pom.xml)
FROM maven:3.9.9-eclipse-temurin-21 AS builder
WORKDIR /app

# Copy pom.xml first so dependencies are cached between builds
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Copy the source and build
COPY src ./src
RUN mvn -B -q clean package -DskipTests

# Stage 2: lightweight Java 21 runtime
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=builder /app/target/admin-system-0.0.1-SNAPSHOT.jar app.jar
EXPOSE 8080
# Memory for Render's free plan (512 MB in all). Besides the heap, Java needs about 210 MB for classes, code and
# threads, so the heap is capped at 200 MB and the rest is capped too: the total stays near 450 MB. A bigger heap
# (the old 75% = 384 MB) went over 512 MB and Render restarted the portal. TieredStopAtLevel=1 compiles less, which
# saves CPU and memory on the small server. On a bigger plan, set JAVA_OPTS on Render (e.g. -Xmx700m ...) instead.
ENV JAVA_OPTS="-Xmx200m -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=40m -Xss512k -XX:+UseSerialGC -XX:MaxDirectMemorySize=32m -XX:TieredStopAtLevel=1"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
