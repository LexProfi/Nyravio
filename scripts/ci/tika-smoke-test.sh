#!/usr/bin/env bash
# Verify the pinned extractor against a real PDF through the Compose network.
set -euo pipefail

config=$(docker compose config --format json)
jq -e '.services.tika | ((.ports // []) | length == 0)' <<< "$config" >/dev/null
jq -e '.services.tika | (.privileged // false) == false and ((.volumes // []) | length == 0)' <<< "$config" >/dev/null
container=$(docker compose ps -q tika)
[ -n "$container" ]
address=$(docker inspect --format '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$container")
[ -n "$address" ]
curl --fail --silent --show-error "http://$address:9998/tika" >/dev/null

pdf=$(mktemp)
trap 'rm -f "$pdf"' EXIT
python3 - "$pdf" <<'PY'
from pathlib import Path
import sys

text = "Nyravio PDF extraction check"
stream = f"BT /F1 16 Tf 72 720 Td ({text}) Tj ET".encode()
objects = [
    b"<< /Type /Catalog /Pages 2 0 R >>",
    b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
    b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    b"<< /Length " + str(len(stream)).encode() + b" >>\nstream\n" + stream + b"\nendstream",
]
data = bytearray(b"%PDF-1.4\n")
offsets = [0]
for number, body in enumerate(objects, 1):
    offsets.append(len(data))
    data.extend(f"{number} 0 obj\n".encode() + body + b"\nendobj\n")
start = len(data)
data.extend(f"xref\n0 {len(offsets)}\n0000000000 65535 f \n".encode())
for offset in offsets[1:]:
    data.extend(f"{offset:010d} 00000 n \n".encode())
data.extend(f"trailer\n<< /Size {len(offsets)} /Root 1 0 R >>\nstartxref\n{start}\n%%EOF\n".encode())
Path(sys.argv[1]).write_bytes(data)
PY
extracted=$(curl --fail --silent --show-error --max-time 30 -X PUT \
    -H 'Content-Type: application/pdf' --data-binary "@$pdf" "http://$address:9998/tika")
[[ "$extracted" == *"Nyravio PDF extraction check"* ]] || {
    echo "FAIL: Tika did not extract the PDF text" >&2; exit 1;
}
echo "PASS: Tika health, private-only port, and PDF text extraction"
