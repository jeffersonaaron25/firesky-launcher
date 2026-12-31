#!/bin/sh
# Reproduce the checked-in, GCM-only browser bundle. No npm or network during a build.
set -eu
out="$(cd "$(dirname "$0")/../app/src/main/assets/phone" && pwd)"
cd "$(mktemp -d)"
npm install --ignore-scripts --no-audit --no-fund --save-exact @noble/ciphers@2.5.0 esbuild@0.25.12
printf '%s\n' 'export { gcm } from "@noble/ciphers/aes.js";' > entry.js
node_modules/.bin/esbuild entry.js --bundle --platform=browser --format=iife --global-name=noble --minify --target=es2020 --outfile="$out/noble.js"
cp node_modules/@noble/ciphers/LICENSE "$out/noble.LICENSE"
