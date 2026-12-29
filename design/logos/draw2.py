#!/usr/bin/env python3
"""The second round: crossings of the first four. Flat, two or three tones each. python3 draw2.py [folder for the PNGs]"""
import subprocess, sys
from pathlib import Path
from draw import HERE, svg, bg, rr, dot, line

RED, PURPLE, BLUE, YELLOW, CREAM, INK = "#E0303C", "#5B33CF", "#1467F5", "#FFC629", "#FFF6E6", "#1B1633"
BUBBLE = "M292,160 H732 A128,128 0 0 1 860,288 V604 A128,128 0 0 1 732,732 H498 L342,872 A24,24 0 0 1 302,854 V732 H292 A128,128 0 0 1 164,604 V288 A128,128 0 0 1 292,160 Z"
PIN = "M512,924 C466,836 200,676 200,436 A312,312 0 0 1 824,436 C824,676 558,836 512,924 Z"

def bars(x, y, heights, step, w, colour, up=True):
    """Bars of sound that stand on y (or are centred on it)."""
    left = x - (len(heights) - 1) * step / 2
    return "".join(line(f"M{left+i*step},{y-h+w/2 if up else y-h/2} V{y-w/2 if up else y+h/2}", colour, w) for i, h in enumerate(heights) if h)

def spire(x, y, w, body, top, colour):
    """The Palace of Culture as the tallest bar: a block and a needle."""
    return f'<path d="M{x-w/2},{y} V{y-body} H{x-w*.24} L{x},{y-body-top} L{x+w*.24},{y-body} H{x+w/2} V{y} Z" fill="{colour}" stroke="{colour}" stroke-width="16" stroke-linejoin="round"/>'

logos = {
    # A face from a network map: two stations and a line that smiles; the dot at its end is you.
    "11-usmiech-trasy": ("Uśmiech trasy", svg(
        bg(RED) + dot(336, 366, 106, CREAM) + dot(688, 366, 106, CREAM) + dot(336, 366, 46, RED) + dot(688, 366, 46, RED) +
        line("M244,606 C326,806 640,842 754,640", CREAM, 96) + dot(766, 614, 106, CREAM) + dot(766, 614, 58, YELLOW))),
    # One stroke: the line runs into town, draws the Palace of Culture and runs on.
    "12-jedna-linia": ("Jedna linia", svg(
        bg(BLUE) + line("M-60,744 H290 V628 H374 V436 H446 V346 L512,170 L578,346 V436 H650 V628 H734 V744 H1084", CREAM, 68) + dot(178, 744, 92, CREAM) + dot(178, 744, 46, RED))),
    # T from the bars of an equaliser, hanging from one line.
    "13-t-z-dzwieku": ("T z dźwięku", svg(
        bg(YELLOW) + "".join(line(f"M{512+dx},280 V{280+h}", INK, 104) for dx, h in ((-312, 34), (-156, 96), (156, 96), (312, 34))) + line("M512,280 V752", INK, 104) + dot(512, 752, 112, INK) + dot(512, 752, 50, YELLOW))),
    # The icon is the tram, and its mouth is a voice.
    "14-caly-tramwaj": ("Cały tramwaj", svg(
        bg(RED) + rr(128, 150, 768, 434, 136, INK) + dot(236, 768, 88, CREAM) + dot(788, 768, 88, CREAM) + bars(512, 768, (30, 118, 178, 88, 30), 68, 42, CREAM, up=False))),
    # The pin of a map with the Palace in it, built from sound.
    "15-palac-w-pinezce": ("Pałac w pinezce", svg(
        bg(YELLOW) + f'<path d="{PIN}" fill="{RED}"/>' + bars(512, 588, (66, 164, 0, 164, 66), 84, 54, CREAM) + spire(512, 580, 38, 256, 132, CREAM))),
    # The skyline inside what it says.
    "16-miasto-mowi": ("Miasto mówi", svg(
        bg(PURPLE) + f'<path d="{BUBBLE}" fill="{CREAM}"/>' + bars(512, 612, (92, 196, 128, 0, 176, 242, 108), 82, 50, PURPLE) + spire(512, 604, 36, 250, 118, RED))),
    # The letter, as a line on the map, in a speech bubble.
    "17-t-w-dymku": ("T w dymku", svg(
        bg(RED) + f'<path d="{BUBBLE}" fill="{CREAM}"/>' + line("M318,324 H706 M512,324 V552", RED, 92) + dot(512, 574, 92, RED) + dot(512, 574, 42, CREAM))),
    # The pin is the tram.
    "18-pinezka-tramwaj": ("Pinezka-tramwaj", svg(
        bg(PURPLE) + f'<path d="{PIN}" fill="{CREAM}"/>' + rr(300, 254, 424, 222, 84, PURPLE) + dot(368, 574, 46, PURPLE) + dot(656, 574, 46, PURPLE) + line("M456,582 Q512,640 568,582", PURPLE, 32))),
    # The Palace of Culture as somebody you know.
    "19-pekin": ("Pekin", svg(
        bg(RED) + f'<path d="M172,858 V742 H262 V676 H352 V372 H402 V300 H446 L512,104 L578,300 H622 V372 H672 V676 H762 V742 H852 V858 Z" fill="{CREAM}" stroke="{CREAM}" stroke-width="44" stroke-linejoin="round"/>' +
        dot(436, 478, 42, INK) + dot(588, 478, 42, INK) + line("M434,580 Q512,664 590,580", INK, 38))),
    # The windscreen shows the town as a voice.
    "20-miasto-w-szybie": ("Miasto w szybie", svg(
        bg(YELLOW) + rr(150, 112, 724, 800, 184, RED) + rr(226, 226, 572, 372, 100, CREAM) + bars(512, 552, (76, 150, 100, 0, 128, 182, 86), 76, 44, RED) + spire(512, 545, 30, 178, 92, RED) +
        dot(312, 750, 62, CREAM) + dot(712, 750, 62, CREAM) + line("M438,744 Q512,812 586,744", CREAM, 36))),
}

if __name__ == "__main__":
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else HERE
    out.mkdir(parents=True, exist_ok=True)
    for key, (_, s) in logos.items():
        (HERE / f"{key}.svg").write_text(s)
        subprocess.run(["rsvg-convert", "-w", "1024", "-o", out / f"{key}.png", HERE / f"{key}.svg"], check=True)
