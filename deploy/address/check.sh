#!/bin/sh
# This machine can take the battery: its server answers and its broker listens. (Connecting to the
# broker without TLS would fill its log with errors.)
curl -fsS -m 2 -o /dev/null "http://127.0.0.1:${API_PORT:-8080}/api/v1/health" && ss -Hltn "sport = :8883" | grep -q .
