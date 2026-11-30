#!/usr/bin/env bash
# Downloads the public SBC fixture PDFs listed in src/test/resources/fixtures/sbc/MANIFEST into
# the git-ignored src/test/resources/fixtures/sbc/pdf/ folder and verifies each SHA-256.
# A file already present is re-verified, not re-downloaded. Any mismatch fails and the bad file
# is removed. The PDFs are data: this script never opens or runs them.
# Usage: scripts/fixtures/fetch-sbc-fixtures.sh
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
manifest="${root}/src/test/resources/fixtures/sbc/MANIFEST"
dest="${root}/src/test/resources/fixtures/sbc/pdf"
max_bytes=10485760

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | cut -d' ' -f1
  else
    shasum -a 256 "$1" | cut -d' ' -f1
  fi
}

mkdir -p "$dest"
failed=0
while read -r sha name url; do
  case "$sha" in '' | '#'*) continue ;; esac
  if ! [[ "$sha" =~ ^[0-9a-f]{64}$ ]] || ! [[ "$name" =~ ^[a-z0-9-]+\.pdf$ ]] \
    || ! [[ "$url" =~ ^https://[A-Za-z0-9./_-]+$ ]]; then
    echo "FAIL: malformed MANIFEST line for ${name:-?}" >&2
    exit 2
  fi
  target="${dest}/${name}"
  if [ ! -f "$target" ]; then
    tmp="$(mktemp "${dest}/.download.XXXXXX")"
    if ! curl --fail --silent --show-error --proto '=https' --proto-redir '=https' \
      --location --max-redirs 3 --max-time 120 --max-filesize "$max_bytes" \
      --output "$tmp" "$url"; then
      rm -f -- "$tmp"
      echo "FAIL: could not download ${name}" >&2
      failed=1
      continue
    fi
    mv -- "$tmp" "$target"
  fi
  actual="$(sha256_of "$target")"
  if [ "$actual" != "$sha" ]; then
    rm -f -- "$target"
    echo "FAIL: ${name} SHA-256 mismatch (expected ${sha}, got ${actual}); file removed" >&2
    failed=1
    continue
  fi
  echo "OK ${name}"
done < "$manifest"
exit "$failed"
