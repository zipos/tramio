#!/usr/bin/env python3
"""Record the narration of the built-in tours.

    python tooling/voice/render.py                       every route, both languages
    python tooling/voice/render.py --route ID --lang pl  part of it
    python tooling/voice/render.py --provider elevenlabs

Reads content/routes/<id>/tour.json and writes audio/<lang>/<poi>.m4a plus
voice.json next to it. A recording is kept while its text, voice and settings stay
the same, so a rerun only records what changed.

Setup, keys and voices: tooling/voice/README.md
"""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import threading
import unicodedata
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ROUTES = ROOT / "content" / "routes"
LANGUAGES = ("pl", "en")
MARKUP = re.compile(r"\{([^{}|]+)\|([^{}|]+)\}")

# Loud and even, because the bus is not quiet. The short silence at the start
# keeps Bluetooth earphones from swallowing the first word.
FILTERS = (
    "silenceremove=start_periods=1:start_threshold=-45dB,"
    "highpass=f=70,"
    "acompressor=threshold=-21dB:ratio=2.5:attack=8:release=120,"
    "loudnorm=I=-15:TP=-1.5:LRA=7,"
    "aresample=32000,adelay=350:all=1,apad=pad_dur=0.25"
)


def spoken(text: str) -> str:
    return MARKUP.sub(r"\2", text)


def caption(text: str) -> str:
    return MARKUP.sub(r"\1", text)


def text_hash(text: str) -> str:
    return hashlib.sha256(text.encode()).hexdigest()[:16]


class Supertonic:
    """Offline neural voice. Model licence: OpenRAIL-M, recordings may be shipped."""

    label = "Supertonic 3"
    takes = 4
    # The model knows straight quotes only and refuses a text with any other kind.
    quotes = str.maketrans({"„": '"', "”": '"', "“": '"', "«": '"', "»": '"', "’": "'", "‘": "'"})

    def __init__(self, threads: int):
        from supertonic import TTS

        self.name = os.environ.get("SUPERTONIC_VOICE", "M2")
        self.key = f"supertonic-3/{self.name}"
        self.tts = TTS(auto_download=True, intra_op_num_threads=threads)
        self.style = self.tts.get_voice_style(voice_name=self.name)

    def speak(self, text: str, lang: str, memorial: bool, take: int, out: Path) -> Path:
        import soundfile

        wav, _ = self.tts.synthesize(
            text.translate(self.quotes),
            voice_style=self.style,
            lang=lang,
            total_steps=12 + 2 * take,
            speed=0.93 if memorial else 1.0,
            silence_duration=0.35,
        )
        path = out.with_suffix(".wav")
        soundfile.write(path, wav.squeeze(), 44100)
        return path


class ElevenLabs:
    """https://elevenlabs.io/docs/api-reference/text-to-speech/convert"""

    label = "ElevenLabs"
    takes = 1  # every take costs credits

    def __init__(self, threads: int):
        self.api_key = os.environ.get("ELEVENLABS_API_KEY")
        self.model = os.environ.get("ELEVENLABS_MODEL", "eleven_multilingual_v2")
        shared = os.environ.get("ELEVENLABS_VOICE_ID")
        self.voices = {
            lang: os.environ.get(f"ELEVENLABS_VOICE_ID_{lang.upper()}", shared) for lang in LANGUAGES
        }
        if not self.api_key or not all(self.voices.values()):
            sys.exit("Set ELEVENLABS_API_KEY and ELEVENLABS_VOICE_ID (or _PL and _EN).")
        self.key = f"{self.model}/{self.voices['pl']}/{self.voices['en']}"

    def speak(self, text: str, lang: str, memorial: bool, take: int, out: Path) -> Path:
        body = {
            "text": text,
            "model_id": self.model,
            "voice_settings": {
                "stability": 0.6 if memorial else 0.5,
                "similarity_boost": 0.75,
                "speed": 0.93 if memorial else 1.0,
            },
            "seed": 1000 + take,
        }
        if self.model != "eleven_multilingual_v2":
            body["language_code"] = lang
        request = urllib.request.Request(
            f"https://api.elevenlabs.io/v1/text-to-speech/{self.voices[lang]}"
            "?output_format=mp3_44100_128",
            data=json.dumps(body).encode(),
            headers={"xi-api-key": self.api_key, "Content-Type": "application/json"},
        )
        path = out.with_suffix(".mp3")
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                path.write_bytes(response.read())
        except urllib.error.HTTPError as err:
            sys.exit(f"ElevenLabs answered {err.code}: {err.read().decode(errors='replace')[:400]}")
        return path


PROVIDERS = {"supertonic": Supertonic, "elevenlabs": ElevenLabs}


# ── Listening back ────────────────────────────────────────────────────────────
# `hex transcribe` is a local speech recogniser. Comparing what it hears with
# the script catches skipped and garbled words. It runs one job at a time.

HEARING = threading.Lock()


def transcribe(path: Path, lang: str) -> str | None:
    with HEARING:
        for _ in range(4):
            done = subprocess.run(
                ["hex", "transcribe", "--language", lang, str(path)],
                capture_output=True,
                text=True,
                check=False,
            )
            if done.returncode == 0 and done.stdout.strip():
                return done.stdout
    return None


def words(text: str) -> list[str]:
    text = unicodedata.normalize("NFC", text.lower()).replace("-", " ")
    return re.sub(r"[^\w\s]", "", text).split()


def distance(a: list[str], b: list[str]) -> int:
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        prev, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            prev, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, prev + (x != y))
    return row[-1]


def word_error_rate(raw: str, heard: str) -> float:
    """The recogniser may write 1944 or the words for it. Accept either."""
    got = words(heard)
    return min(
        distance(words(form(raw)), got) / max(1, len(words(form(raw)))) for form in (spoken, caption)
    )


# ── Rendering ─────────────────────────────────────────────────────────────────


def encode(source: Path, target: Path) -> float:
    target.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        ["ffmpeg", "-y", "-loglevel", "error", "-i", str(source), "-af", FILTERS]
        + ["-ac", "1", "-c:a", "aac", "-b:a", "40k", "-movflags", "+faststart"]
        + ["-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact", str(target)],
        check=True,
    )
    probe = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0"]
        + [str(target)],
        check=True,
        capture_output=True,
        text=True,
    )
    return round(float(probe.stdout), 2)


def render(provider, job: dict, listen: bool, good_enough: float) -> dict | None:
    """Record one text. Returns None if an existing recording could not be beaten."""
    raw, lang = job["raw"], job["lang"]
    best = None
    with tempfile.TemporaryDirectory(prefix="tramio-voice-") as tmp:
        if job["improve"]:
            heard = transcribe(job["target"], lang)
            wer = word_error_rate(raw, heard) if heard else 1.0
            if wer <= good_enough:
                return None
            best = (wer, None, heard)
        for take in range(provider.takes if listen else 1):
            source = provider.speak(
                spoken(raw), lang, job["memorial"], take, Path(tmp) / f"take{take}"
            )
            heard = transcribe(source, lang) if listen else None
            wer = word_error_rate(raw, heard) if heard else None
            if best is None or (wer is not None and (best[0] is None or wer < best[0])):
                best = (wer, source, heard)
            if wer is None or wer <= good_enough:
                break
        if best[1] is None:
            return None
        seconds = encode(best[1], job["target"])
    return {"seconds": seconds, "wer": best[0], "heard": best[2]}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--provider", choices=PROVIDERS, default="supertonic")
    parser.add_argument("--route", action="append", help="route id, repeatable")
    parser.add_argument("--lang", choices=LANGUAGES)
    parser.add_argument("--jobs", type=int, default=2)
    parser.add_argument("--threads", type=int, default=3, help="CPU threads per job")
    parser.add_argument("--good-enough", type=float, default=0.04, help="stop at this word error rate")
    parser.add_argument(
        "--improve",
        action="store_true",
        help="listen to existing recordings too and replace the ones a new take beats",
    )
    parser.add_argument("--no-listen", action="store_true", help="skip the speech recogniser check")
    parser.add_argument("--list", action="store_true", help="only say what would be recorded")
    args = parser.parse_args()

    ids = args.route or sorted(p.parent.name for p in ROUTES.glob("*/tour.json"))
    provider_cls = PROVIDERS[args.provider]
    voice_name = {"supertonic": f"supertonic-3/{os.environ.get('SUPERTONIC_VOICE', 'M2')}"}
    provider = None if args.list else provider_cls(args.threads)
    voice_key = provider.key if provider else voice_name.get(args.provider, args.provider)

    ledgers: dict[str, dict] = {}
    jobs = []
    for route_id in ids:
        folder = ROUTES / route_id
        tour = json.loads((folder / "tour.json").read_text())
        ledger_path = folder / "voice.json"
        ledger = json.loads(ledger_path.read_text()) if ledger_path.exists() else {}
        wanted = {f"{poi['id']}:{lang}" for poi in tour["pois"] for lang in LANGUAGES}
        for stale in set(ledger) - wanted:
            poi_id, lang = stale.rsplit(":", 1)
            (folder / "audio" / lang / f"{poi_id}.m4a").unlink(missing_ok=True)
            del ledger[stale]
        ledgers[route_id] = ledger
        for poi in tour["pois"]:
            for lang in (args.lang,) if args.lang else LANGUAGES:
                raw = poi["narratives"][lang]
                target = folder / "audio" / lang / f"{poi['id']}.m4a"
                have = ledger.get(f"{poi['id']}:{lang}")
                current = bool(
                    have
                    and target.exists()
                    and have["text"] == text_hash(spoken(raw))
                    and have["voice"] == voice_key
                )
                if current and not args.improve:
                    continue
                jobs.append(
                    {
                        "route": route_id,
                        "poi": poi["id"],
                        "lang": lang,
                        "raw": raw,
                        "memorial": poi["tone"] == "memorial",
                        "target": target,
                        "improve": current,
                    }
                )

    characters = sum(len(spoken(job["raw"])) for job in jobs)
    print(f"{len(jobs)} recordings to make, {characters} characters, voice {voice_key}", flush=True)
    if args.list:
        for job in jobs:
            print(f"  {job['route']} {job['poi']} {job['lang']}")
        return

    listen = not args.no_listen and shutil.which("hex") is not None
    if args.improve and not listen:
        sys.exit("--improve needs hex to compare takes.")
    if not listen:
        print("Recordings are not checked by a speech recogniser. Listen to them yourself.")
    writing = threading.Lock()
    doubtful = []
    failed = []

    def run(job: dict) -> None:
        try:
            result = render(provider, job, listen, args.good_enough)
        except Exception as err:  # one bad text must not cost the rest of the night
            failed.append(job)
            print(f"{job['route']} {job['poi']} {job['lang']}: FAILED, {err}", flush=True)
            return
        if result is None:
            print(f"{job['route']} {job['poi']} {job['lang']}: kept", flush=True)
            return
        with writing:
            ledger = ledgers[job["route"]]
            ledger[f"{job['poi']}:{job['lang']}"] = {
                "seconds": result["seconds"],
                "text": text_hash(spoken(job["raw"])),
                "voice": voice_key,
                "label": provider.label,
            }
            path = ROUTES / job["route"] / "voice.json"
            path.write_text(json.dumps(ledger, indent=2, sort_keys=True, ensure_ascii=False) + "\n")
            wer = result["wer"]
            note = "not checked" if wer is None else f"wer {wer:.1%}"
            print(f"{job['route']} {job['poi']} {job['lang']}: {result['seconds']} s, {note}", flush=True)
            if wer is None or wer > 0.10:
                doubtful.append((job, wer, result["heard"]))

    with ThreadPoolExecutor(max_workers=args.jobs) as pool:
        for _ in pool.map(run, jobs):
            pass

    if doubtful:
        print("\nWorth a listen:")
        for job, wer, heard in sorted(doubtful, key=lambda d: -(d[1] or 1)):
            print(f"\n{job['target']}  ({'?' if wer is None else f'{wer:.0%}'})")
            print(f"  script: {spoken(job['raw'])}")
            print(f"  heard:  {(heard or '').strip()}")
    if failed:
        sys.exit(f"\n{len(failed)} recordings failed, see above. Run again to retry them.")


if __name__ == "__main__":
    main()
