"""检查双端调试包的标识、配对证书和手表核心资源。"""
import hashlib
import json
import os
from pathlib import Path
import re
import ssl
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = 'com.leonlee.velaai'
VERSION = '1.1.1'
WATCH = ROOT / f'watch/dist/{PACKAGE}.debug.{VERSION}.rpk'
PHONE = ROOT / 'android/app/build/outputs/apk/debug/app-debug.apk'
SDK = Path(os.getenv('ANDROID_HOME') or os.getenv('ANDROID_SDK_ROOT') or Path.home() / 'Android/Sdk')
TOOLS = SDK / 'build-tools/36.0.0'


def require(condition, reason):
    if not condition:
        raise SystemExit(reason)


def verify():
    pem = (ROOT / 'watch/sign/debug/certificate.pem').read_text()
    cert = ssl.PEM_cert_to_DER_cert(pem)
    digest = hashlib.sha256(cert).hexdigest()
    raw = WATCH.read_bytes()
    require(b'RPK Sig Block 42' in raw and cert in raw, '手表签名块中未找到本地调试证书')
    with zipfile.ZipFile(WATCH) as bundle:
        manifest = json.loads(bundle.read('manifest.json'))
        require(manifest['package'] == PACKAGE and manifest['versionName'] == VERSION, '手表包名或版本不匹配')
        source = json.loads((ROOT / 'watch/src/manifest.json').read_text(encoding='utf-8'))
        require(manifest['versionCode'] == source['versionCode'], '手表构建号与源码不一致')
        settings = bundle.read('pages/settings/index.js').decode('utf-8')
        require(manifest['versionName'] in settings and 'versionName' in settings and
                not re.search(r'VelaAI\s*·\s*\d+\.\d+\.\d+', settings),
                '手表设置页必须使用清单中的版本号')
        require(bundle.testzip() is None, '手表资源损坏')
        require('preview.js' not in bundle.namelist(), '误打包预览资源')
        for name in bundle.namelist():
            require(not name.endswith(('.pem', '.p12', '.jks')), '手表包中存在签名文件')
            if name.endswith('.js'):
                content = bundle.read(name)
                require(b'example.invalid' not in content, '手表包中发现预览配置')
                require(not re.search(rb"""\brequire\(["']\./""", content), f'未打包的相对依赖 {name}')
        ime = bundle.read('pages/ime/index.js')
        require(b'common/ime/dictionary.js' in ime and b'common/ime/pinyin-index.js' in ime,
                '手表调试包缺少拼音字典或九键索引')
    result = subprocess.check_output([TOOLS / 'apksigner', 'verify', '--print-certs', PHONE], text=True)
    require(digest in result.lower(), '手机签名不匹配')
    package = subprocess.check_output([TOOLS / 'aapt', 'dump', 'badging', PHONE], text=True).splitlines()[0]
    require(f"name='{PACKAGE}'" in package and f"versionName='{VERSION}'" in package, '手机包名或版本不匹配')
    print('双端包名、版本和证书匹配，APK 签名校验通过。证书 SHA-256 为', digest)


if __name__ == '__main__':
    verify()
