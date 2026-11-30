#!/usr/bin/env bash
# Downloads the public SBC fixture PDFs listed in src/test/resources/fixtures/sbc/MANIFEST into
# the git-ignored src/test/resources/fixtures/sbc/pdf/ folder and verifies each SHA-256.
# A file already present is re-verified, not re-downloaded. Any mismatch fails and the bad file
# is removed. Redirects are not followed, and an empty MANIFEST fails. The PDFs are data: this
# script never opens or runs them.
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
entries=0
tmp=""
trap 'rm -f -- "${tmp:-}"' EXIT
# The `|| [ -n ... ]` keeps a last line that has no trailing newline.
while read -r sha name url || [ -n "${sha:-}" ]; do
  case "$sha" in '' | '#'*) continue ;; esac
  entries=$((entries + 1))
  if ! [[ "$sha" =~ ^[0-9a-f]{64}$ ]] || ! [[ "$name" =~ ^[a-z0-9-]+\.pdf$ ]] \
    || ! [[ "$url" =~ ^https://[A-Za-z0-9./_-]+$ ]]; then
    echo "FAIL: malformed MANIFEST line for ${name:-?}" >&2
    exit 2
  fi
  target="${dest}/${name}"
  if [ ! -f "$target" ]; then
    tmp="$(mktemp "${dest}/.download.XXXXXX")"
    # -q first: ignore any ~/.curlrc. No redirects are followed, so only the listed host is used.
    if ! curl -q --fail --silent --show-error --proto '=https' \
      --max-time 120 --max-filesize "$max_bytes" \
      --output "$tmp" "$url"; then
      rm -f -- "$tmp"
      echo "FAIL: could not download ${name}" >&2
      failed=1
      continue
    fi
    mv -- "$tmp" "$target"
    tmp=""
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
if [ "$entries" -eq 0 ]; then
  echo "FAIL: no fixtures listed in MANIFEST" >&2
  exit 2
fi
exit "$failed"
