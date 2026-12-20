#!/usr/bin/env bash
# 仅为本地配对调试生成证书。任何已有凭据都不会被覆盖。
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
dir=.local/signing
mkdir -p "$dir" watch/sign/debug
if [[ -s $dir/debug.p12 && -s $dir/password && -s watch/sign/debug/private.pem && -s watch/sign/debug/certificate.pem ]]; then
  echo '已存在本地调试签名。'
  exit 0
fi
for name in "$dir/debug.p12" "$dir/password" watch/sign/debug/{private,certificate}.pem; do
  if [[ -e $name ]]; then echo '检测到不完整的签名配置，已停止以免覆盖。' >&2; exit 1; fi
done
openssl rand -hex 24 > "$dir/password"
openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days 3650 -subj '/CN=VelaAI local development/O=VelaAI' \
  -keyout watch/sign/debug/private.pem -out watch/sign/debug/certificate.pem 2>"$dir/generation.log"
openssl pkcs12 -export -in watch/sign/debug/certificate.pem -inkey watch/sign/debug/private.pem \
  -name velaai -out "$dir/debug.p12" -passout "file:$dir/password"
echo '已生成手机和手表共用的调试签名。'
