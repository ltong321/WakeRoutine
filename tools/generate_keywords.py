#!/usr/bin/env python3
"""Encode raw wake phrases into sherpa-onnx keyword tokens.

Run after installing the tokenizer dependencies:
    python -m pip install "sherpa-onnx==2.0.4" pypinyin sentencepiece
    python tools/generate_keywords.py

Each @alias becomes its own encoded asset file. The app loads exactly one asset for
the selected wake word. Rebuild the APK after changing the assets.
The model's en.phone lexicon is needed here but is not packaged into the APK.
"""

from __future__ import annotations

import argparse
import re
from pathlib import Path

from sherpa_onnx import text2token


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_MODEL = (
    ROOT
    / ".tools"
    / "model"
    / "sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20"
)
DEFAULT_RAW = ROOT / "keywords" / "keywords_raw.txt"
DEFAULT_OUT_DIR = ROOT / "android" / "app" / "src" / "main" / "assets" / "kws"
ALIAS_PATTERN = re.compile(r"^[a-z0-9_]+$")


def output_name(alias: str) -> str:
    """Keep the original 豆包豆包 asset name; other options get an alias suffix."""
    if alias == "doubao_doubao":
        return "keywords.txt"
    return f"keywords_{alias}.txt"


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL)
    parser.add_argument("--raw", type=Path, default=DEFAULT_RAW)
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    tokens_path = args.model_dir / "tokens.txt"
    lexicon_path = args.model_dir / "en.phone"
    for path in (tokens_path, lexicon_path, args.raw):
        if not path.is_file():
            raise SystemExit(f"missing input: {path}")

    source_lines = args.raw.read_text(encoding="utf-8-sig").splitlines()
    phrases: list[str] = []
    options: list[str] = []
    aliases: list[str] = []
    seen_aliases: set[str] = set()
    for line_number, line in enumerate(source_lines, 1):
        stripped = line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        # The raw format is: 中文词 :1.0 #0.25 @alias
        words = stripped.split()
        phrase = words[0]
        # For a pure-Chinese phrase the first column is the complete phrase.
        # English lexicon words may be used by joining leading non-option fields.
        index = 1
        while index < len(words) and not words[index].startswith((":", "#", "@")):
            phrase += " " + words[index]
            index += 1
        phrases.append(phrase)
        options.append(" ".join(words[index:]))
        if not any(flag in options[-1] for flag in (":", "#", "@")):
            raise SystemExit(
                f"line {line_number}: expected at least one of :score/#threshold/@alias"
            )
        alias = next(
            (part[1:] for part in options[-1].split() if part.startswith("@")),
            "",
        )
        if not alias or not ALIAS_PATTERN.fullmatch(alias):
            raise SystemExit(
                f"line {line_number}: expected @alias using lowercase letters, digits or _"
            )
        if alias in seen_aliases:
            raise SystemExit(f"line {line_number}: duplicate alias @{alias}")
        seen_aliases.add(alias)
        aliases.append(alias)

    if not phrases:
        raise SystemExit(f"no phrases in {args.raw}")

    encoded = text2token(
        phrases,
        str(tokens_path),
        tokens_type="phone+ppinyin",
        lexicon=str(lexicon_path),
    )
    if len(encoded) != len(phrases):
        raise SystemExit("text2token skipped a line; check for unsupported characters")
    for phrase, tokens in zip(phrases, encoded):
        if not tokens:
            raise SystemExit(f"empty token list for phrase: {phrase}")

    args.out_dir.mkdir(parents=True, exist_ok=True)
    for phrase, tokens, option, alias in zip(
        phrases,
        encoded,
        options,
        aliases,
        strict=True,
    ):
        line = f"{' '.join(tokens)} {option}".rstrip()
        path = args.out_dir / output_name(alias)
        path.write_text(line + "\n", encoding="utf-8", newline="\n")
        print(f"{path.name}: {line}")
    print(f"Wrote {len(encoded)} keyword asset(s) to {args.out_dir}")


if __name__ == "__main__":
    main()
