#!/usr/bin/env bash
set -euo pipefail
folder="$(mktemp -d)"
trap 'rm -f "$folder/test.p12"; rmdir "$folder"' EXIT
keytool -genkeypair -keystore "$folder/test.p12" -storetype PKCS12 -alias loopback \
    -storepass testing -keyalg EC -validity 1 -dname CN=localhost -ext SAN=IP:127.0.0.1
java -ea -cp build/tests -Djavax.net.ssl.keyStore="$folder/test.p12" \
    -Djavax.net.ssl.keyStorePassword=testing -Djavax.net.ssl.trustStore="$folder/test.p12" \
    -Djavax.net.ssl.trustStorePassword=testing app.shielddns.TransportTest
