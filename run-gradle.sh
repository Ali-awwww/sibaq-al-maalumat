#!/usr/bin/env bash
# Run Gradle with the runtime egress proxy (parsed from $https_proxy at
# runtime — no credential is stored in this file or in gradle.properties).
# Usage: ./run-gradle.sh [gradle args...]
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME=/home/hatch/workspace/.toolchain/jre21/jdk-21.0.13.1+2
# The sandbox's network shim breaks Java's default IPv6-mapped loopback and
# egress sockets (client<->daemon dispatch fails with EPIPE; HTTPS through
# the egress proxy resets). Force IPv4 for every JVM Gradle spawns.
# Gradle strips -Djava.net.preferIPv4Stack from org.gradle.jvmargs, so it
# must ride in JAVA_TOOL_OPTIONS, which the daemon inherits from the client.
export JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"

PROXY_OPTS=()
proxy="${https_proxy:-${HTTPS_PROXY:-}}"
if [ -n "$proxy" ]; then
  p="${proxy#*://}"
  cred="${p%@*}"
  hp="${p#*@}"
  user="${cred%%:*}"
  pass="${cred#*:}"
  host="${hp%%:*}"
  port="${hp##*:}"
  PROXY_OPTS=(
    "-Djava.net.preferIPv4Stack=true"
    "-Djavax.net.ssl.trustStore=/home/hatch/workspace/.toolchain/certs/egress-truststore.p12"
    "-Djavax.net.ssl.trustStorePassword=changeit"
    "-Djavax.net.ssl.trustStoreType=PKCS12"
    "-Dhttps.proxyHost=$host" "-Dhttps.proxyPort=$port"
    "-Dhttps.proxyUser=$user" "-Dhttps.proxyPassword=$pass"
    "-Dhttp.proxyHost=$host" "-Dhttp.proxyPort=$port"
    "-Dhttp.proxyUser=$user" "-Dhttp.proxyPassword=$pass"
    "-Dhttp.nonProxyHosts=localhost|127.0.0.1"
    "-Djdk.http.auth.tunneling.disabledSchemes="
    "-Djdk.http.auth.proxying.disabledSchemes="
  )
fi
exec ./gradlew "${PROXY_OPTS[@]}" "$@"
