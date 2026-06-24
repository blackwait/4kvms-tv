#!/bin/sh
# Gradle wrapper script
DIR="$(cd "$(dirname "$0")" && pwd)"
exec java $JAVA_OPTS -cp "$DIR/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
