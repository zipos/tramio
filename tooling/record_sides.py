#!/usr/bin/env python3
"""Record the four short clips that go before a story: "Po lewej.", "On your right."...

    uv run --with supertonic --with soundfile tooling/record_sides.py

A one-second clip is too short for the loudness filter of record.py, so its level is set to that of
the stories by hand. Writes content/voice/<side>-<lang>.m4a and sides.json.
"""

import json
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from record import ROOT, Supertonic, distance, transcribe, words  # noqa: E402

CLIPS = {
    "left-pl": "Po lewej stronie.",
    "right-pl": "Po prawej stronie.",
    "left-en": "On your left.",
    "right-en": "On your right.",
}
OUT = ROOT / "content" / "voice"


def probe(path: Path, what: str) -> float:
    done = subprocess.run(
        ["ffmpeg", "-hide_banner", "-i", str(path), "-af", "silenceremove=start_periods=1:start_threshold=-45dB,volumedetect", "-f", "null", "-"],
        capture_output=True, text=True, check=True,
    )
    return float(done.stderr.split(what)[1].split()[0])


def main() -> None:
    voice = Supertonic(3)
    story = sorted((ROOT / "content/stories").glob("*/pl.m4a"))[0]
    level = probe(story, "mean_volume:")
    longest = {"pl": 0.0, "en": 0.0}
    OUT.mkdir(exist_ok=True)
    for name, text in CLIPS.items():
        lang = name[-2:]
        best = None
        with tempfile.TemporaryDirectory() as tmp:
            for take in range(5):
                raw = voice.speak(text, lang, False, take, Path(tmp) / f"{take}")
                heard = transcribe(raw, lang) or ""
                wrong = distance(words(text), words(heard))
                if best is None or wrong < best[0]:
                    best = (wrong, raw, heard.strip())
                if wrong == 0:
                    break
            gain = level - probe(best[1], "mean_volume:")
            target = OUT / f"{name}.m4a"
            subprocess.run(
                ["ffmpeg", "-y", "-loglevel", "error", "-i", str(best[1]), "-af",
                 "silenceremove=start_periods=1:start_threshold=-45dB,areverse,silenceremove=start_periods=1:start_threshold=-45dB,areverse,"
                 f"highpass=f=70,volume={gain:.1f}dB,alimiter=limit=0.84:level=false,aresample=32000,adelay=350:all=1,apad=pad_dur=0.1",
                 "-ac", "1", "-c:a", "aac", "-b:a", "40k", "-movflags", "+faststart", "-map_metadata", "-1", str(target)],
                check=True,
            )
        seconds = float(subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(target)], capture_output=True, text=True, check=True).stdout)
        longest[lang] = max(longest[lang], round(seconds, 2))
        print(f"{name}: {seconds:.2f} s, heard {best[2]!r}")
    (OUT / "sides.json").write_text(json.dumps(longest) + "\n")


if __name__ == "__main__":
    main()
