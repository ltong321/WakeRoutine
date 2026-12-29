#!/usr/bin/env python3
"""Offline desktop check for a sherpa-onnx keyword-spotting model.

Examples (run with a Python environment that has sherpa-onnx 2.0.4, numpy,
and soundfile-independent Python stdlib, from the repository root):

    python tools/verify_keyword.py \
        --audio .tools/model/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20/test_wavs/zh_5.wav \
        --keywords-file .tools/model/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20/test_wavs/keywords.txt \
        --output .tools/verify_official.json

    python tools/verify_keyword.py \
        --audio path/to/doubao.wav \
        --keywords-file android/app/src/main/assets/kws/keywords.txt \
        --output .tools/verify_doubao.json

This verifies the model on the desktop; it is not a phone inference or
accuracy measurement. Only 16-bit mono PCM WAV files are accepted.
"""

from __future__ import annotations

import argparse
import json
import time
import wave
from pathlib import Path

import numpy as np
import sherpa_onnx


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_MODEL = (
    ROOT
    / ".tools"
    / "model"
    / "sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20"
)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir", type=Path, default=DEFAULT_MODEL)
    parser.add_argument("--audio", type=Path, required=True)
    parser.add_argument("--keywords-file", type=Path, required=True)
    parser.add_argument(
        "--output",
        type=Path,
        help="Write the JSON result here (UTF-8) in addition to printing a summary.",
    )
    parser.add_argument("--keywords-score", type=float, default=1.0)
    parser.add_argument("--keywords-threshold", type=float, default=0.25)
    parser.add_argument("--num-trailing-blanks", type=int, default=1)
    parser.add_argument("--max-active-paths", type=int, default=4)
    parser.add_argument(
        "--encoder-chunk-size",
        type=int,
        choices=(8, 16),
        default=16,
        help="Internal encoder chunk size; this model ships both chunk-8 and chunk-16 files.",
    )
    parser.add_argument("--num-threads", type=int, default=1)
    return parser.parse_args()


def read_wav_16k_mono(path: Path) -> tuple[np.ndarray, int]:
    with wave.open(str(path), "rb") as wav:
        channels = wav.getnchannels()
        sample_width = wav.getsampwidth()
        sample_rate = wav.getframerate()
        frames = wav.getnframes()
        if channels != 1:
            raise SystemExit(f"{path}: expected mono, got {channels} channels")
        if sample_width != 2:
            raise SystemExit(f"{path}: expected 16-bit PCM, got {sample_width * 8}-bit")
        raw = wav.readframes(frames)
    samples = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    return samples, sample_rate


def main() -> None:
    args = parse_args()
    model = args.model_dir
    prefix = f"epoch-13-avg-2-chunk-{args.encoder_chunk_size}-left-64"
    names = {
        "encoder": f"encoder-{prefix}.int8.onnx",
        "decoder": f"decoder-{prefix}.onnx",
        "joiner": f"joiner-{prefix}.int8.onnx",
        "tokens": "tokens.txt",
    }
    for label, filename in names.items():
        path = model / filename
        if not path.is_file():
            raise SystemExit(f"missing {label}: {path}")
    if not args.keywords_file.is_file():
        raise SystemExit(f"missing keywords file: {args.keywords_file}")
    if not args.audio.is_file():
        raise SystemExit(f"missing audio: {args.audio}")

    samples, sample_rate = read_wav_16k_mono(args.audio)
    if sample_rate != 16000:
        raise SystemExit(f"{args.audio}: this KWS model expects 16000 Hz, got {sample_rate}")

    spotter = sherpa_onnx.KeywordSpotter(
        tokens=str(model / names["tokens"]),
        encoder=str(model / names["encoder"]),
        decoder=str(model / names["decoder"]),
        joiner=str(model / names["joiner"]),
        keywords_file=str(args.keywords_file),
        num_threads=args.num_threads,
        sample_rate=16000,
        feature_dim=80,
        max_active_paths=args.max_active_paths,
        keywords_score=args.keywords_score,
        keywords_threshold=args.keywords_threshold,
        num_trailing_blanks=args.num_trailing_blanks,
        provider="cpu",
    )
    stream = spotter.create_stream()
    hits: list[dict[str, object]] = []
    started = time.perf_counter()
    chunk = 1600  # 0.1 seconds at 16 kHz
    fed = 0

    def consume(now_samples: int) -> None:
        while spotter.is_ready(stream):
            spotter.decode_stream(stream)
            result = spotter.get_result(stream).strip()
            if result:
                hits.append(
                    {
                        "keyword": result,
                        "time_seconds": round(min(now_samples, len(samples)) / sample_rate, 3),
                    }
                )
                spotter.reset_stream(stream)

    for start in range(0, len(samples), chunk):
        part = samples[start : start + chunk]
        fed += len(part)
        stream.accept_waveform(sample_rate, part)
        consume(fed)

    # A short zero tail gives trailing blanks a chance to commit a hit.
    tail = np.zeros(int(0.66 * sample_rate), dtype=np.float32)
    tail_step = 1600
    for start in range(0, len(tail), tail_step):
        stream.accept_waveform(sample_rate, tail[start : start + tail_step])
        consume(fed)
    stream.input_finished()
    consume(fed)
    elapsed = time.perf_counter() - started

    result = {
        "engine": f"sherpa-onnx {getattr(sherpa_onnx, 'version', '2.0.4')}",
        "audio": str(args.audio),
        "sample_rate": sample_rate,
        "duration_seconds": round(len(samples) / sample_rate, 3),
        "keywords_file": str(args.keywords_file),
        "num_threads": args.num_threads,
        "encoder_chunk_size": args.encoder_chunk_size,
        "max_active_paths": args.max_active_paths,
        "keywords_score": args.keywords_score,
        "keywords_threshold": args.keywords_threshold,
        "num_trailing_blanks": args.num_trailing_blanks,
        "hit_count": len(hits),
        "hits": hits,
        "elapsed_seconds": round(elapsed, 3),
        "note": "Desktop model check only; not a phone or accuracy test.",
    }
    text = json.dumps(result, ensure_ascii=False, indent=2)
    print(text)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(text + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
