#!/usr/bin/env bash
# Puts the local stack back in the state scripts/demo.sh expects, without restarting the service:
# no stored order lines and an empty dead-letter topic.
source "$(dirname "$0")/lib.sh"
DLT="$TOPIC.DLT"

kafka_topics() {
  "$CONTAINER_CLI" exec "$KAFKA_CONTAINER" /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 "$@"
}

echo "→ removing all order lines"
"$CONTAINER_CLI" exec "$POSTGRES_CONTAINER" psql -U orderlines -d orderlines -q -c 'TRUNCATE order_line'

echo "→ emptying $DLT"
if kafka_topics --list | grep -qx "$DLT"; then
  kafka_topics --delete --topic "$DLT"
  # Deletion is asynchronous. The topic cannot be recreated while it is still marked for deletion.
  for _ in $(seq 1 30); do kafka_topics --list | grep -qx "$DLT" || break; sleep 1; done
fi
kafka_topics --create --if-not-exists --topic "$DLT" --partitions 1 >/dev/null

echo "✓ reset done"
