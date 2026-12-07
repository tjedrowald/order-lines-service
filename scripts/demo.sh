#!/usr/bin/env bash
# A guided run through the service's behaviour. Needs `docker compose up -d` and `./gradlew bootRun`.
source "$(dirname "$0")/lib.sh"
EVENTS="$SCRIPT_DIR/events"
ORDER="ORD-DEMO-1"

if [[ "$(curl -s -o /dev/null -w '%{http_code}' "$API/orders/$ORDER/lines")" == "200" ]]; then
  echo "$ORDER already has lines from an earlier run, so every event below would be skipped as stale."
  echo "Run scripts/reset.sh first."
  exit 1
fi

echo "1. An order is placed with two lines (event at 10:00)."
publish "$EVENTS/01-order-placed.json"; await_lines "$ORDER" "2026-05-01T10:00:00Z"; pause

echo "2. The customer changes it: two cables now, wallbox removed (event at 11:00)."
publish "$EVENTS/02-order-changed.json"; await_lines "$ORDER" "2026-05-01T11:00:00Z"; pause

echo "3. A delayed event from 10:30 arrives late. It still has the wallbox and adds a third line."
echo "   It is older than the stored snapshot, so it is skipped as a whole. Nothing comes back."
SKIPPED_BEFORE="$(stale_skips)"
publish "$EVENTS/03-late-event.json"; sleep 3; get_lines "$ORDER"
echo "  The service log says 'Skipped order-updated event ...', and the metric counts it:"
echo "  order_lines_snapshots_skipped_as_stale_total went from $SKIPPED_BEFORE to $(stale_skips)"; pause

echo "4. A broken event (quantity 0) and a wrongly keyed event go to the dead-letter topic without retries."
publish "$EVENTS/04-invalid-quantity.json"
publish "$EVENTS/01-order-placed.json" "WRONG-KEY"
sleep 3; dead_letters; pause

echo "5. The REST API writes through the same use case (server time, so newer than every event above)."
echo "→ PUT /orders/$ORDER/lines"
curl -s -o /dev/null -w '  HTTP %{http_code}\n' -X PUT "$API/orders/$ORDER/lines" -H 'Content-Type: application/json' -d '{
  "lines": [ { "lineNo": 1, "sku": "SKU-CHARGE-CABLE-T2", "quantity": 1, "unitPrice": { "value": 24900, "currency": "EUR" } } ]
}'
get_lines "$ORDER"

echo "6. An invalid request is rejected with problem details."
curl -s -w '\n  HTTP %{http_code}\n' -X PUT "$API/orders/$ORDER/lines" -H 'Content-Type: application/json' \
  -d '{ "lines": [ { "lineNo": 1, "sku": "X", "quantity": 1, "unitPrice": { "value": 1, "currency": "XYZ" } } ] }' | sed 's/^/  /'
