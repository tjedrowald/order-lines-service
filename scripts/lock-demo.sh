#!/usr/bin/env bash
# Shows the per-order advisory lock at work, without touching any code.
#   scripts/lock-demo.sh [seconds]       (default 10)
#
# A separate database session takes the lock of ORD-DEMO-1 and holds it, the way a concurrent writer would.
# Meanwhile a PUT for that order waits, and a PUT for another order does not.
source "$(dirname "$0")/lib.sh"
HOLD="${1:-10}"
ORDER="ORD-DEMO-1"
OTHER="ORD-OTHER-1"
KEY="order_line:$ORDER"
BODY='{ "lines": [ { "lineNo": 1, "sku": "SKU-CHARGE-CABLE-T2", "quantity": 3, "unitPrice": { "value": 24900, "currency": "EUR" } } ] }'

sql() {
  "$CONTAINER_CLI" exec "$POSTGRES_CONTAINER" psql -U orderlines -d orderlines "$@"
}

put_lines() {
  curl -s -o /dev/null -w "HTTP %{http_code} after %{time_total}s" -X PUT "$API/orders/$1/lines" \
    -H 'Content-Type: application/json' -d "$BODY"
}

echo "1. Another session takes the lock of $ORDER and holds it for ${HOLD}s."
echo "   SELECT pg_advisory_xact_lock(hashtextextended('$KEY', 0))"
sql -q -c "BEGIN; SELECT pg_advisory_xact_lock(hashtextextended('$KEY', 0)); SELECT pg_sleep($HOLD); COMMIT;" >/dev/null &
HOLDER=$!
trap 'kill $HOLDER 2>/dev/null || true' EXIT
for _ in $(seq 1 20); do
  [[ "$(sql -tAc "SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND granted")" -gt 0 ]] && break
  sleep 0.25
done
pause

echo "2. PUT /orders/$ORDER/lines: the service asks for the same lock, so it waits."
RESULT="$(mktemp)"
put_lines "$ORDER" >"$RESULT" &
WRITER=$!
sleep 1
echo "   pg_locks right now:"
sql -c "
  SELECT l.pid,
         CASE WHEN a.application_name = 'psql' THEN 'other session' ELSE 'order-lines-service' END AS holder,
         l.granted
  FROM pg_locks l JOIN pg_stat_activity a USING (pid)
  WHERE l.locktype = 'advisory'
  ORDER BY l.granted DESC" | sed 's/^/   /'

echo "3. PUT /orders/$OTHER/lines: a different order, a different lock, so no waiting."
echo "   $(put_lines "$OTHER")"
echo

echo "4. Waiting for the other session to commit..."
wait "$WRITER"
echo "   PUT /orders/$ORDER/lines: $(cat "$RESULT")"
rm -f "$RESULT"
get_lines "$ORDER"
