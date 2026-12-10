#!/usr/bin/env bash
# LedgerFlow DLQ replay helper (ADR-0014, docs/runbooks.md section 1).
# Re-publishes one dead-lettered usage event to metering.usage with its
# ORIGINAL eventId, so ingestion deduplicates if the event was partially
# applied. Never generates a new eventId for a replay.
#
# Usage: ./scripts/dlq-replay.sh <eventId>
#   1. Lists the DLQ record for <eventId> and shows it for confirmation.
#   2. Asks for confirmation, then re-publishes the exact payload.
#   3. Prints the follow-up: confirm the event appears in usage_events.
#
# Fix the cause before replaying, or the replay fails the same way.
# Requires the local docker compose stack to be up.
set -euo pipefail

EVENT_ID="${1:-}"
if [ -z "$EVENT_ID" ]; then
  echo "usage: $0 <eventId>" >&2
  exit 2
fi

TMP="$(mktemp)"
trap 'rm -f "$TMP"' EXIT

echo "--- reading metering.usage.dlq for eventId=$EVENT_ID ---"
docker compose exec -T kafka kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 \
  --topic metering.usage.dlq --from-beginning --max-messages 1000 \
  --timeout-ms 10000 > "$TMP" 2>/dev/null || true

RECORD="$(grep -F "\"eventId\": \"$EVENT_ID\"" "$TMP" | head -n 1 || true)"
if [ -z "$RECORD" ]; then
  # Fallback: the payload may use a different field spelling; show matches on the bare id.
  RECORD="$(grep -F "$EVENT_ID" "$TMP" | head -n 1 || true)"
fi
if [ -z "$RECORD" ]; then
  echo "No DLQ record found for eventId=$EVENT_ID (checked up to 1000 DLQ records)." >&2
  echo "List the DLQ directly: docker compose exec kafka kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic metering.usage.dlq --from-beginning" >&2
  exit 1
fi

echo "Found DLQ record:"
echo "$RECORD"
echo
read -r -p "Re-publish this exact payload to metering.usage? [y/N] " answer
case "$answer" in
  y|Y) ;;
  *) echo "Aborted — nothing was re-published."; exit 0 ;;
esac

printf '%s' "$RECORD" | docker compose exec -T kafka kafka-console-producer.sh \
  --bootstrap-server localhost:9092 --topic metering.usage
echo
echo "Re-published with the original eventId. Confirm with:"
echo "  GET /api/v1/metering/subscriptions/<id>/usage (or the dashboard)"
echo "and check the DLQ stops growing. If the consumer rejects it again,"
echo "it will return to metering.usage.dlq — fix the cause first."
