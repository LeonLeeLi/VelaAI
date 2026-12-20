#!/usr/bin/env bash
set -euo pipefail

output="${1:?请指定 AAR 输出路径}"
sha256=9c40fd1c5409bb948523d503af71e2978ae522c35636afe7d64f474c0f6bc195
entry='interconnect_dev_test_demo/libs/xms-wearable-lib_1.4_release.aar'
url='https://cdn.cnbj3-fusion.fds.api.mi-img.com/quickapp-vela/interconnect_dev_test_demo.zip'

verify() {
    printf '%s  %s\n' "$sha256" "$1" | sha256sum --check --status
}

if [[ -f "$output" ]] && verify "$output"; then
    exit 0
fi
mkdir -p "$(dirname "$output")"
workdir="$(mktemp -d "$(dirname "$output")/.xms.XXXXXXXX")"
trap 'rm -r "$workdir"' EXIT
curl --fail --silent --show-error --location --retry 2 --max-time 120 "$url" -o "$workdir/sdk.zip"
unzip -p "$workdir/sdk.zip" "$entry" > "$workdir/sdk.aar"
if ! verify "$workdir/sdk.aar"; then
    echo '小米互联 SDK 文件校验失败。' >&2
    exit 1
fi
mv "$workdir/sdk.aar" "$output"
