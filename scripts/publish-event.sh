#!/usr/bin/env bash
# Publishes one event file to the order-updated topic.
#   scripts/publish-event.sh scripts/events/01-order-placed.json [key]
source "$(dirname "$0")/lib.sh"
publish "$@"
