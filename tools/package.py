"""只从明确的源码目录和已校验的成对测试包生成交付压缩包。"""
import hashlib
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

from verify import ROOT, WATCH, PHONE, VERSION, verify

OUT = ROOT / 'artifacts'
PREFIX = f'VelaAI-{VERSION}'
FOLDERS = (
    'android/app/src', 'android/gradle/wrapper', 'android/scripts',
    'watch/src', 'tools', 'docs', 'protocol', 'tests',
)
FILES = (
    'README.md', 'LICENSE', '.gitignore', 'watch/package.json', 'watch/package-lock.json',
    'android/.gitignore', 'android/build.gradle.kts', 'android/app/build.gradle.kts',
    'android/gradle.properties', 'android/gradlew', 'android/gradlew.bat', 'android/settings.gradle.kts',
)
EXCLUDE = {'.local', '__pycache__', 'sign', 'node_modules', '.gradle', 'build', 'dist', '.git'}
FORBIDDEN = {'.pem', '.p12', '.jks', '.keystore', '.key', '.env', '.aar', '.apk', '.rpk', '.pyc', '.log'}


def source_paths():
    for name in FILES:
        yield ROOT / name
    for directory in FOLDERS:
        for path in sorted((ROOT / directory).rglob('*')):
            if EXCLUDE.intersection(path.relative_to(ROOT).parts) or not path.is_file():
                continue
            if path.is_symlink() or path.suffix.lower() in FORBIDDEN or path.name.startswith('.env'):
                raise ValueError(f'意外的本地文件 {path.name}')
            yield path


def checksum(path):
    return f'{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.name}\n'


def main():
    verify()
    OUT.mkdir(exist_ok=True)
    rpk = OUT / f'{PREFIX}-watch.rpk'
    apk = OUT / f'{PREFIX}-android.apk'
    for original, copy in [(WATCH, rpk), (PHONE, apk)]:
        if original.read_bytes() != copy.read_bytes():
            raise ValueError('产物和构建目录不一致，请先执行 bash tools/build.sh')
    source = OUT / f'{PREFIX}-source.zip'
    kit = OUT / f'{PREFIX}-test.zip'
    with ZipFile(source, 'w', ZIP_DEFLATED) as bundle:
        for path in source_paths():
            bundle.write(path, f'{PREFIX}/' + path.relative_to(ROOT).as_posix())
    with ZipFile(kit, 'w', ZIP_DEFLATED) as bundle:
        for path in [rpk, apk]:
            bundle.write(path, path.name)
        bundle.writestr('SHA256SUMS', checksum(rpk) + checksum(apk))
        for name in ['LICENSE', 'docs/安装与排错.md', 'docs/隐私说明.md', 'docs/字典许可.txt', 'docs/watch-preview.png']:
            bundle.write(ROOT / name, Path(name).name)
    for path in (source, kit):
        with ZipFile(path) as bundle:
            if bundle.testzip() is not None:
                raise ValueError(f'压缩文件损坏 {path.name}')
    (OUT / 'SHA256SUMS').write_text(''.join(map(checksum, (apk, rpk, source, kit))), encoding='utf-8')


if __name__ == '__main__':
    main()
