# The only place where code written by students runs. See app/services/code_sandbox.py for the limits it runs under.
#   docker build -t edugraph-sandbox:1 ai-service/sandbox
FROM python:3.12-alpine
RUN apk add --no-cache coreutils g++ openjdk17-jdk \
 && ln -sf /usr/lib/jvm/java-17-openjdk/bin/java /usr/local/bin/java \
 && ln -sf /usr/lib/jvm/java-17-openjdk/bin/javac /usr/local/bin/javac
USER 65534:65534
WORKDIR /work
