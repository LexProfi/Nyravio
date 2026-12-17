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
images='[]'
for service in nyravio tika db; do
    ref=$(jq -er --arg service "$service" '.services[$service].image' <<< "$compose")
    if [ "$service" = nyravio ]; then
        identity=$expected_id
        ref=nyravio:verify
    elif [[ "$ref" =~ ^[^@]+@sha256:[0-9a-f]{64}$ ]]; then
        docker pull "$ref"
        identity=$(docker inspect --format '{{.Id}}' "$ref")
    else
        case "$service:$ref" in
            tika:nyravio-tika:local|db:nyravio-pgvector:local) ;;
            *) echo "FAIL: unexpected mutable deployment image: $service $ref" >&2; exit 1 ;;
        esac
        jq -e --arg service "$service" '.services[$service].build | type == "object"' <<< "$compose" >/dev/null
        identity=$(docker inspect --format '{{.Id}}' "$ref")
    fi
    [[ "$identity" =~ ^sha256:[0-9a-f]{64}$ ]] || { echo "FAIL: invalid image ID: $service" >&2; exit 1; }
    images=$(jq -cn --argjson prior "$images" --arg service "$service" --arg image "$ref" --arg id "$identity" \
        '$prior + [{service:$service,image:$image,image_id:$id}]')
done
jq -n \
    --arg scanner "$scanner_version" --arg database "$db_status" \
    --arg scanned_at "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
    --arg candidate_id "$expected_id" --argjson resolved "$images" \
    '{scanner:$scanner,database:$database,scanned_at:$scanned_at,candidate_image_id:$candidate_id,images:$resolved}' \
    > "$output/grype-metadata.json"

for service in nyravio tika db; do
    ref=$(jq -er --arg service "$service" '.[]|select(.service==$service)|.image' <<< "$images")
    identity=$(jq -er --arg service "$service" '.[]|select(.service==$service)|.image_id' <<< "$images")
    grype "docker:$ref" --output json > "$output/grype-$service.json"
    jq -e '.matches | type == "array"' "$output/grype-$service.json" >/dev/null
    printf '%s %s %s scan preserved\n' "$service" "$ref" "$identity"
done
tika_id=$(jq -er '.[]|select(.service=="tika")|.image_id' <<< "$images")
tika_ref=$(jq -er '.[]|select(.service=="tika")|.image' <<< "$images")
jq --arg id "$tika_id" --arg ref "$tika_ref" '
    if all(.statements[]; .service == "tika" and .image == "nyravio-tika:local"
        and .image_id == "$TIKA_IMAGE_ID")
    then .statements |= map(.image = $ref | .image_id = $id)
    else error("invalid VEX template") end
' security/deployment-vex.json > "$output/deployment-vex.json"
python3 scripts/ci/assess-deployment-vulnerabilities.py "$output" "$output/deployment-vex.json"
