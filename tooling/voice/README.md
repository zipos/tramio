# Narration recordings

`render.py` records the texts in `content/routes/*/tour.json` and saves them as
`audio/<lang>/<poi>.m4a`. The files are committed and ship inside the app, so a
ride needs neither a network nor a speech engine on the phone.

Only new and changed texts are recorded. `npm run content:build` stops if a
recording no longer matches its text.

## Offline voice (default)

[Supertonic 3](https://github.com/supertone-inc/supertonic), voice `M2`, runs on
a laptop CPU at about three times real time. No key, no cost. The model licence
(OpenRAIL-M) allows shipping the recordings and requires saying that the speech
is synthetic, which the app does on every route page.

```sh
python3 -m venv ~/.venvs/tramio-voice
~/.venvs/tramio-voice/bin/pip install supertonic soundfile
~/.venvs/tramio-voice/bin/python tooling/voice/render.py --list   # what is missing
~/.venvs/tramio-voice/bin/python tooling/voice/render.py
npm run content:build
```

It also needs `ffmpeg`. With `hex` installed, every take is transcribed and
compared with the script, and the best of up to four takes is kept. Recordings
with more than one word in ten misheard are listed at the end.

`--improve --good-enough 0.01` listens to finished recordings as well and
replaces those that a new take beats. Worth a run before a release: it finds
stumbles such as a doubled syllable in a name.

`SUPERTONIC_VOICE=F2` picks another voice (`M1`-`M5`, `F1`-`F5`).

## ElevenLabs

```sh
export ELEVENLABS_API_KEY=…          # from elevenlabs.io, never commit it
export ELEVENLABS_VOICE_ID=…         # or ELEVENLABS_VOICE_ID_PL and _EN
export ELEVENLABS_MODEL=eleven_multilingual_v2   # optional
python3 tooling/voice/render.py --provider elevenlabs --route warsaw-bus-713-716-west
npm run content:build
```

Try one route first. `--list` prints the number of characters, which is what
ElevenLabs charges for. Changing the voice records everything again, because
the voice is part of the fingerprint. The app credits the voice that was used.
