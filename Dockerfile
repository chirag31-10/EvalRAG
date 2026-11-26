FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src/main ./src/main
RUN --mount=type=cache,target=/root/.m2 mvn -B -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /build/target/evalrag-*.jar /app/evalrag.jar
COPY src/test/resources/eval/golden_dataset.json /app/eval/golden_dataset.json

ENV SPRING_PROFILES_ACTIVE=demo \
    EVALRAG_EVAL_OWASP_FIXTURE=/app/eval/golden_dataset.json \
    JAVA_TOOL_OPTIONS="-Xmx192m -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=48m -XX:ActiveProcessorCount=2 -XX:+ExitOnOutOfMemoryError"
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/evalrag.jar"]
