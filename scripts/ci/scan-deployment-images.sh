#!/usr/bin/env bash
# Scan the exact application image and pinned default Compose dependencies.
set -euo pipefail

[ "$#" -eq 2 ] || { echo "Usage: $0 OUTPUT_DIR EXPECTED_IMAGE_ID" >&2; exit 1; }
output=$1
expected_id=$2
mkdir -p "$output"
actual_id=$(docker inspect --format '{{.Id}}' nyravio:verify)
[ "$actual_id" = "$expected_id" ] || { echo "FAIL: candidate image changed" >&2; exit 1; }

compose=$(docker compose config --format json)
[ "$(jq -r '.services | keys | sort | join(",")' <<< "$compose")" = 'db,nyravio,tika' ] || {
    echo "FAIL: unexpected default Compose services" >&2; exit 1;
}
scanner_version=$(grype version)
printf '%s\n' "$scanner_version"
grype db update
db_status=$(grype db status)
printf '%s\n' "$db_status"
printf '%s\n' "$compose" | jq '{images: [.services | to_entries[] | {service: .key, image: .value.image}]}' > "$output/compose-images.json"
jq -n --slurpfile images "$output/compose-images.json" \
    --arg scanner "$scanner_version" --arg database "$db_status" \
    --arg scanned_at "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
    --arg candidate_id "$expected_id" \
    '{scanner:$scanner,database:$database,scanned_at:$scanned_at,candidate_image_id:$candidate_id,images:$images[0].images}' \
    > "$output/grype-metadata.json"

blocking=0
for service in nyravio tika db; do
    if [ "$service" = nyravio ]; then
        ref=nyravio:verify
        identity=$expected_id
    else
        ref=$(jq -er --arg service "$service" '.services[$service].image' <<< "$compose")
        [[ "$ref" =~ ^[^@]+@sha256:[0-9a-f]{64}$ ]] || {
            echo "FAIL: unpinned deployment image: $service" >&2; exit 1;
        }
        identity=${ref##*@}
        docker pull "$ref"
        docker image inspect "$ref" >/dev/null
    fi
    grype "docker:$ref" --output json > "$output/grype-$service.json"
    jq -e '.matches | type == "array"' "$output/grype-$service.json" >/dev/null
    count=$(jq '[.matches[] | select(.vulnerability.severity == "Critical" or .vulnerability.severity == "High")] | length' "$output/grype-$service.json")
    printf '%s %s %s high/critical findings: %s\n' "$service" "$ref" "$identity" "$count"
    jq -r '.matches[] | select(.vulnerability.severity == "Critical" or .vulnerability.severity == "High") | [.vulnerability.id, .vulnerability.severity, .artifact.name, .artifact.version, (.vulnerability.fix.versions[0] // "")] | @tsv' "$output/grype-$service.json"
    blocking=$((blocking + count))
done
[ "$blocking" -eq 0 ] || { echo "FAIL: $blocking release-blocking deployment image findings" >&2; exit 1; }
