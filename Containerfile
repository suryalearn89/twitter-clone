FROM docker.io/mwader/static-ffmpeg:7.1.1 AS tools
FROM docker.io/library/eclipse-temurin:21-jre
COPY --from=tools /ffmpeg /ffprobe /usr/local/bin/
COPY target/twitter-0.1-SNAPSHOT.jar /app.jar
USER 10001
ENV CONTAINERIZED=yes
ENTRYPOINT ["java","-Xmx384m","-XX:ActiveProcessorCount=2","-jar","/app.jar"]
