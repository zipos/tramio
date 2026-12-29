#!/usr/bin/env python3
"""Puts a released .ipa on top of altstore.json, the address AltStore asks for new versions.

    python3 tooling/altstore.py Tramio-0.1.0.ipa docs/releases/0.1.0.md
"""

import datetime
import hashlib
import json
import pathlib
import plistlib
import re
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
SOURCE = ROOT / "altstore.json"
DOWNLOADS = "https://github.com/zipos/tramio/releases/download"

ipa, notes = map(pathlib.Path, sys.argv[1:])
with zipfile.ZipFile(ipa) as z:
    info = plistlib.loads(z.read(next(n for n in z.namelist() if re.fullmatch(r"Payload/[^/]+\.app/Info\.plist", n))))

source = json.loads(SOURCE.read_text())
app = source["apps"][0]
assert info["CFBundleIdentifier"] == app["bundleIdentifier"], info["CFBundleIdentifier"]

version = info["CFBundleShortVersionString"]
entry = {
    "version": version,
    "buildVersion": info["CFBundleVersion"],
    "date": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "localizedDescription": notes.read_text().split("\n\n")[0].strip(),
    "downloadURL": f"{DOWNLOADS}/v{version}/{ipa.name}",
    "size": ipa.stat().st_size,
    "sha256": hashlib.sha256(ipa.read_bytes()).hexdigest(),
    "minOSVersion": info["MinimumOSVersion"],
}
app["versions"] = [entry] + [v for v in app["versions"] if v["version"] != version]
# AltStore compares this list with the app and warns about anything that is missing from it.
app["appPermissions"] = {"entitlements": [], "privacy": {k: v for k, v in sorted(info.items()) if k.endswith("UsageDescription")}}
SOURCE.write_text(json.dumps(source, indent=2, ensure_ascii=False) + "\n")
print(json.dumps(entry, indent=2, ensure_ascii=False))
