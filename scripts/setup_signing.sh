#!/usr/bin/env bash
# One-time setup: create the key that signs AudioGrabber.apk and store it as GitHub secrets.
#
# Android only installs an update over an existing app when both are signed with the same key.
# This script makes that key once, on your machine, and hands it to GitHub Actions as two
# encrypted secrets. Nothing is written to the repository.
#
# Needs: keytool (comes with any JDK), openssl, and the GitHub CLI (`gh auth login` done).
# Usage: scripts/setup_signing.sh [owner/repo]     (default: the repo of the current folder)
set -euo pipefail

repo="${1:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}"

for tool in keytool openssl gh base64; do
  command -v "$tool" >/dev/null || { echo "Missing required tool: $tool" >&2; exit 1; }
done

if gh secret list --repo "$repo" | grep -q '^AG_KEYSTORE_B64'; then
  echo "A signing key is already set for $repo. Leaving it alone."
  echo "Replacing it would stop new builds installing over the app already on your phone."
  exit 0
fi

workdir="$(mktemp -d)"
trap 'rm -rf "$workdir"' EXIT
password="$(openssl rand -hex 24)"

keytool -genkeypair \
  -keystore "$workdir/sideload.jks" -storetype PKCS12 \
  -alias audiograbber -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass "$password" -keypass "$password" \
  -dname "CN=AudioGrabber sideload key" >/dev/null 2>&1

base64 < "$workdir/sideload.jks" | tr -d '\n' | gh secret set AG_KEYSTORE_B64 --repo "$repo"
printf '%s' "$password" | gh secret set AG_KEYSTORE_PASSWORD --repo "$repo"

echo "Signing key stored for $repo. The next build is signed with it."
echo "The key exists only in the repository's secrets. If those are ever deleted, run this"
echo "script again and uninstall the app once before installing the next build."
