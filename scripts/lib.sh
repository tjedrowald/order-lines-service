#!/usr/bin/env bash
# Shared helpers for the demo scripts. Works with Docker or Podman.
set -euo pipefail

CONTAINER_CLI="${CONTAINER_CLI:-$(command -v docker >/dev/null 2>&1 && echo docker || echo podman)}"
KAFKA_CONTAINER="order-lines-kafka"
POSTGRES_CONTAINER="order-lines-postgres"
TOPIC="orders.order-updated.v1"
API="${API:-http://localhost:8080}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# publish <event.json> [key]: publishes the event, keyed on its data.orderId unless a key is given.
publish() {
  local file="$1"
  local key="${2:-$(jq -r '.data.orderId' "$file")}"
  echo "→ publishing $(basename "$file") with key $key"
  printf '%s|%s\n' "$key" "$(jq -c . "$file")" |
    "$CONTAINER_CLI" exec -i "$KAFKA_CONTAINER" /opt/kafka/bin/kafka-console-producer.sh \
      --bootstrap-server localhost:9092 --topic "$TOPIC" \
      --property parse.key=true --property key.separator='|'
}

# get_lines <orderId>: prints the API response for the order's lines.
get_lines() {
  echo "→ GET /orders/$1/lines"
  curl -s -w '\n  HTTP %{http_code}\n' "$API/orders/$1/lines" | sed 's/^/  /'
}

# dead_letters: prints every message on the dead-letter topic, with the headers saying why it is there.
dead_letters() {
  echo "→ messages on $TOPIC.DLT"
  "$CONTAINER_CLI" exec "$KAFKA_CONTAINER" /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server localhost:9092 --topic "$TOPIC.DLT" --from-beginning --timeout-ms 5000 \
    --property print.key=true --property print.headers=true --property print.value=false \
    --property headers.separator=$'\n' --property key.separator=$'\n' 2>/dev/null |
    grep -a -E '^kafka_dlt-exception-cause-fqcn:|^kafka_dlt-exception-message:' |
    sed -E 's/^kafka_dlt-exception-cause-fqcn:/cause:   /; s/^kafka_dlt-exception-message:.*threw exception; /message: /' |
    cut -c1-200 | sed 's/^/  /' || true
}

# await_lines <orderId> <lastChangedAt>: polls until the order's last applied change is the expected one, then prints it.
# On a cold start the consumer needs a few seconds to join its group, so a fixed sleep is not enough.
await_lines() {
  for _ in $(seq 1 30); do
    if curl -s "$API/orders/$1/lines" | jq -e --arg at "$2" '.lastChangedAt == $at' >/dev/null 2>&1; then break; fi
    sleep 1
  done
  get_lines "$1"
}

# stale_skips: the service's count of snapshots skipped as stale, since it started.
stale_skips() {
  curl -s "$API/actuator/prometheus" | awk '/^order_lines_snapshots_skipped_as_stale_total/ { print $2; found = 1 } END { if (!found) print 0 }'
}

pause() {
  echo
  read -r -p "  (enter to continue) " _
  echo
}
