#!/usr/bin/env python3
"""从固定版本的 Unihan 生成手表端拼音字典。"""

import argparse
import hashlib
import io
import json
import re
import unicodedata
import urllib.request
import zipfile
from collections import defaultdict
from pathlib import Path

URL = "https://www.unicode.org/Public/17.0.0/ucd/Unihan.zip"
SHA256 = "f7a48b2b545acfaa77b2d607ae28747404ce02baefee16396c5d2d7a8ef34b5e"
OUTPUT = Path(__file__).resolve().parents[2] / "watch/src/common/ime/dictionary.js"
CANDIDATE_LIMIT = 72
COMPLETION_LIMIT = 12
DIGIT_BY_LETTER = str.maketrans("abcdefghijklmnopqrstuvwxyz", "22233344455566677778889999")
FREQUENCY = re.compile(r"([^\s(]+)\((\d+)\)")


def normalize(reading):
    decomposed = unicodedata.normalize("NFD", reading.lower()).replace("u\u0308", "v")
    pinyin = "".join(char for char in decomposed if not unicodedata.combining(char))
    return pinyin if re.fullmatch(r"[a-z]{1,6}", pinyin) else ""


def rows(archive, filename):
    with archive.open(filename) as stream:
        for line in io.TextIOWrapper(stream, encoding="utf-8"):
            if line.startswith("U+"):
                code, field, value = line.strip().split("\t", 2)
                yield chr(int(code[2:], 16)), field, value


def build(archive):
    # 按读音记录实际字频，同一个字的不同声调合并计数。
    frequencies = defaultdict(lambda: defaultdict(int))
    sources = defaultdict(dict)
    for char, field, value in rows(archive, "Unihan_Readings.txt"):
        if field == "kHanyuPinlu":
            for reading, count in FREQUENCY.findall(value):
                pinyin = normalize(reading)
                if pinyin:
                    frequencies[pinyin][char] += int(count)
                    sources[pinyin][char] = 3
        elif field in ("kMandarin", "kHanyuPinyin"):
            readings = value.split()
            priority = 2 if field == "kMandarin" else 1
            if field == "kHanyuPinyin":
                readings = [reading for entry in readings for reading in entry.split(":")[-1].split(",")]
            for reading in readings:
                pinyin = normalize(reading)
                if pinyin:
                    sources[pinyin][char] = max(priority, sources[pinyin].get(char, 0))

    simplified = defaultdict(list)
    for char, field, value in rows(archive, "Unihan_Variants.txt"):
        if field == "kSimplifiedVariant":
            simplified[char].extend(chr(int(code[2:], 16)) for code in value.split())

    # 对没有字频的字，用《通用规范汉字表》的等级优先展示常用字。
    general_use = {}
    for char, field, value in rows(archive, "Unihan_OtherMappings.txt"):
        if field == "kTGH":
            index = int(value.split(":")[-1])
            general_use[char] = 1 if index <= 3500 else (2 if index <= 6500 else 3)

    result = {}
    for pinyin in sorted(sources, key=lambda reading: (-max(frequencies[reading].values(), default=0), reading)):
        chars = sources[pinyin]
        counts = frequencies[pinyin]
        # 读音相同的简化字承接对应繁体字的字频，并在同频时优先显示。
        for char, count in list(counts.items()):
            for variant in simplified.get(char, ()):
                if variant in chars:
                    counts[variant] = max(count, counts[variant])

        ordered = sorted(chars, key=lambda char: (
            -counts[char],
            char in simplified and char not in simplified[char],
            general_use.get(char, 4),
            -chars[char],
            not 0x4E00 <= ord(char) <= 0x9FFF,
            char,
        ))
        result[pinyin] = "".join(ordered[:CANDIDATE_LIMIT])
    return result


def build_index(dictionary):
    exact = defaultdict(list)
    completions = defaultdict(list)
    for pinyin in dictionary:
        digits = pinyin.translate(DIGIT_BY_LETTER)
        exact[digits].append(pinyin)
        for length in range(1, len(digits)):
            options = completions[digits[:length]]
            if len(options) < COMPLETION_LIMIT:
                options.append(pinyin)
    return {digits: exact[digits] + completions[digits] for digits in sorted(exact.keys() | completions.keys())}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, help="已下载的 Unihan.zip 路径")
    parser.add_argument("--output", type=Path, default=OUTPUT, help="字典路径，同目录下生成 pinyin-index.js")
    options = parser.parse_args()
    index_output = options.output.with_name("pinyin-index.js")
    if index_output.resolve() == options.output.resolve():
        parser.error("字典文件名与生成的索引冲突")

    if options.source:
        content = options.source.read_bytes()
    else:
        with urllib.request.urlopen(URL, timeout=30) as response:
            content = response.read()

    if hashlib.sha256(content).hexdigest() != SHA256:
        parser.error("Unihan.zip 的 SHA-256 校验失败")

    with zipfile.ZipFile(io.BytesIO(content)) as archive:
        dictionary = build(archive)
    options.output.parent.mkdir(parents=True, exist_ok=True)
    generated = (
        "// 由 tools/dictionary/build.py 从 Unicode Unihan 17.0.0 生成。\n"
        "// Unicode 许可原文见 docs/字典许可.txt。\n"
        "export default " + json.dumps(dictionary, ensure_ascii=False, indent=2) + "\n"
    )
    options.output.write_text(generated, encoding="utf-8")
    index = build_index(dictionary)
    index_rows = ",\n".join(
        f'  "{digits}": {json.dumps(readings, separators=(",", ":"))}'
        for digits, readings in index.items()
    )
    index_output.write_text(
        "// 由 tools/dictionary/build.py 从拼音字典生成。\n"
        "// 每个数字前缀先列出完整匹配，再列出最多 12 个补全。\n"
        "export default {\n" + index_rows + "\n}\n",
        encoding="utf-8",
    )
    print(f"已生成 {len(dictionary)} 个拼音音节和 {len(index)} 个数字前缀。")


if __name__ == "__main__":
    main()
