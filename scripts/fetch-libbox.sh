#!/usr/bin/env bash
# Download the sing-box Android libbox AAR used by CampusSplit.
#
# SagerNet/sing-box v1.14.6 (latest stable checked 2026-11-30) does NOT publish
# libbox.aar. Its release assets are SFA-*.apk, desktop packages, and
# sing-box-*-android-*.tar.gz CLI tarballs. The gomobile AAR that matches that
# sing-box version is published by singbox-android/libbox under the same version.
#
# Exact URL:
#   https://github.com/singbox-android/libbox/releases/download/1.14.6/libbox.aar
set -euo pipefail

LIBBOX_VERSION="1.14.6"
LIBBOX_URL="https://github.com/singbox-android/libbox/releases/download/${LIBBOX_VERSION}/libbox.aar"
EXPECTED_SHA256="bac5c1d8e2f0c47cf3a9baa64250e8b5fd4a6075c0a41846df31006c1698ba95"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="${ROOT}/app/libs/libbox.aar"
TMP="${DEST}.tmp"

mkdir -p "${ROOT}/app/libs"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

if [[ -f "${DEST}" ]]; then
  actual="$(sha256_of "${DEST}")"
  if [[ "${actual}" == "${EXPECTED_SHA256}" ]]; then
    echo "libbox.aar already present (${LIBBOX_VERSION})"
    exit 0
  fi
  echo "existing libbox.aar hash mismatch, re-downloading" >&2
  rm -f "${DEST}"
fi

echo "Downloading ${LIBBOX_URL}"
curl -fL --retry 5 --retry-delay 2 -o "${TMP}" "${LIBBOX_URL}"
actual="$(sha256_of "${TMP}")"
if [[ "${actual}" != "${EXPECTED_SHA256}" ]]; then
  echo "sha256 mismatch: expected ${EXPECTED_SHA256} got ${actual}" >&2
  rm -f "${TMP}"
  exit 1
fi
# AAR is a zip; the local file(1) type is "Android package".
if ! unzip -tqq "${TMP}"; then
  echo "downloaded file is not a valid zip/aar" >&2
  rm -f "${TMP}"
  exit 1
fi
mv "${TMP}" "${DEST}"
echo "saved ${DEST} ($(wc -c < "${DEST}") bytes) sing-box libbox ${LIBBOX_VERSION}"
