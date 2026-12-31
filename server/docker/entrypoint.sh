#!/bin/sh
set -eu

# "join" fetches the certificates from the first of two servers instead of making its own.
[ "${1:-}" != join ] || exec /app/bin/venus-local-server "$@"

# A self-signed certificate is enough: the battery does not verify the server certificate on the
# upload path. Generated once and kept in the certs volume.
KEYSTORE="${KEYSTORE:-/certs/server.p12}"
PASSWORD="${KEYSTORE_PASSWORD:-venus-local}"
if [ ! -f "$KEYSTORE" ]; then
  echo "Generating TLS certificate in $KEYSTORE"
  mkdir -p "$(dirname "$KEYSTORE")"
  tmp="$(mktemp -d)"
  openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
    -subj "/CN=marstekcloud.com" \
    -addext "subjectAltName=DNS:marstekcloud.com,DNS:*.marstekcloud.com,DNS:hamedata.com,DNS:*.hamedata.com" \
    -keyout "$tmp/key.pem" -out "$tmp/cert.pem" 2>/dev/null
  openssl pkcs12 -export -in "$tmp/cert.pem" -inkey "$tmp/key.pem" -out "$KEYSTORE" -passout "pass:$PASSWORD" -name venus-local
  rm -rf "$tmp"
fi

# The same for the MQTT broker container, which reads PEM files from the shared certs volume.
MQTT_CERT="$(dirname "$KEYSTORE")/mqtt-cert.pem"
MQTT_KEY="$(dirname "$KEYSTORE")/mqtt-key.pem"
if [ ! -f "$MQTT_CERT" ] || [ ! -f "$MQTT_KEY" ]; then
  echo "Generating MQTT TLS certificate in $MQTT_CERT"
  openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
    -subj "/CN=iot.eu-west-3.amazonaws.com" \
    -addext "subjectAltName=DNS:*.iot.eu-west-3.amazonaws.com" \
    -keyout "$MQTT_KEY" -out "$MQTT_CERT" 2>/dev/null
  # The broker runs as its own user; the volume itself stays private to these two containers.
  chmod 0644 "$MQTT_KEY" "$MQTT_CERT"
fi

exec /app/bin/venus-local-server "$@"
