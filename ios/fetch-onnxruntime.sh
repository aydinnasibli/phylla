#!/bin/sh
# Fetches ONNX Runtime, which runs Listen mode's own voice, into
# ios/Frameworks (not kept in git: 139 MB). Run once before building the app.
# Microsoft offers no Swift package; this is the library from its NuGet one.
set -eu
# The last one without Microsoft's usage reports (1.29 sends them unless told not to).
version=1.28.0
sum=769d1d3ea8ab6cd69f737c9dd4d4462aa4ad0ccfa106eaf506efc40d7bead5db
out="$(cd "$(dirname "$0")" && pwd)/Frameworks"
[ "$(cat "$out/onnxruntime.version" 2>/dev/null)" = "$version" ] && exit 0
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
curl -fL --retry 3 -o "$tmp/ort.zip" "https://api.nuget.org/v3-flatcontainer/microsoft.ml.onnxruntime/$version/microsoft.ml.onnxruntime.$version.nupkg"
echo "$sum  $tmp/ort.zip" | shasum -a 256 -c - >/dev/null
unzip -q "$tmp/ort.zip" runtimes/ios/native/onnxruntime.xcframework.zip -d "$tmp"
unzip -q "$tmp/runtimes/ios/native/onnxruntime.xcframework.zip" -d "$tmp/xc"
rm -rf "$out/onnxruntime.xcframework"
mkdir -p "$out"
mv "$(find "$tmp/xc" -name onnxruntime.xcframework -maxdepth 2)" "$out/"
echo "$version" > "$out/onnxruntime.version"
