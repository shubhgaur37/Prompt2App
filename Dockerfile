# The startup script packages the backend on the host using the Maven wrapper
# and its cached dependencies. The container only needs Java and the JAR.
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN groupadd --system prompt2app && useradd --system --gid prompt2app prompt2app \
    && mkdir -p /app/logs && chown -R prompt2app:prompt2app /app
COPY target/Prompt2App-*.jar app.jar
USER prompt2app
EXPOSE 8080 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
