#!/usr/bin/env python3
"""Ten logo prototypes, 1024 x 1024, full bleed. python3 draw.py"""
import math, subprocess
from pathlib import Path
HERE = Path(__file__).resolve().parent
RED, PURPLE, BLUE, YELLOW, CREAM, INK = "#DB2B39", "#6B3FD4", "#0A7AFF", "#FFC629", "#FFF6E6", "#17142B"

def svg(body, defs=""):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="1024" height="1024"><defs>{defs}</defs>{body}</svg>'
def lin(i, a, b, x1=0, y1=0, x2=0, y2=1, mid=None):
    m = f'<stop offset=".55" stop-color="{mid}"/>' if mid else ""
    return f'<linearGradient id="{i}" x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}"><stop offset="0" stop-color="{a}"/>{m}<stop offset="1" stop-color="{b}"/></linearGradient>'
def bg(f): return f'<rect width="1024" height="1024" fill="{f}"/>'
def rr(x, y, w, h, r, f, extra=""): return f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{r}" fill="{f}" {extra}/>'
def dot(x, y, r, f, extra=""): return f'<circle cx="{x}" cy="{y}" r="{r}" fill="{f}" {extra}/>'
def line(d, c, w, extra=""): return f'<path d="{d}" fill="none" stroke="{c}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round" {extra}/>'

# The Palace of Culture as a few steps and a spire, standing on y=0, 1 unit = 1 px at scale 1.
PALACE = "M-150,0 V-70 H-104 V-150 H-74 V-300 H-50 V-352 H-30 V-392 H-12 L0,-520 L12,-392 H30 V-352 H50 V-300 H74 V-150 H104 V-70 H150 V0 Z"

logos = {}

# 1 The tram that speaks: its front is a speech bubble.
logos["01-mowiacy-tramwaj"] = ("Mówiący tramwaj", "Przód tramwaju jest dymkiem", svg(
    bg("url(#a)") +
    f'<path d="M342,176 H682 A130,130 0 0 1 812,306 V628 A130,130 0 0 1 682,758 H516 L352,880 A22,22 0 0 1 317,861 V756 A130,130 0 0 1 212,628 V306 A130,130 0 0 1 342,176 Z" fill="{RED}"/>' +
    rr(402, 220, 220, 44, 22, YELLOW) +
    rr(278, 304, 468, 232, 62, INK) +
    f'<g clip-path="url(#w)"><path d="M250,480 L426,304 H520 L250,574 Z" fill="#fff" opacity=".13"/></g>' +
    dot(330, 646, 44, CREAM) + dot(694, 646, 44, CREAM) +
    line("M448,636 Q512,690 576,636", CREAM, 26), lin("a", "#FFD84F", "#FFB91A") + '<clipPath id="w"><rect x="278" y="304" width="468" height="232" rx="62"/></clipPath>'))

# 2 T as a line on a network map.
logos["02-t-jak-trasa"] = ("T jak trasa", "Litera T narysowana jak linia na planie sieci", svg(
    bg(RED) + line("M232,318 H792", "#fff", 96) + line("M512,318 V726", "#fff", 96) +
    dot(512, 318, 100, "#fff") + dot(512, 318, 50, RED) + dot(512, 746, 116, "#fff") + dot(512, 746, 70, BLUE)))

# 3 A pin that talks.
bars = [(-128, 86), (-64, 190), (0, 268), (64, 150), (128, 96)]
logos["03-pinezka-z-glosem"] = ("Pinezka z głosem", "Miejsce na mapie, które mówi", svg(
    bg("url(#a)") +
    f'<path d="M512,880 C470,800 236,650 236,428 A276,276 0 0 1 788,428 C788,650 554,800 512,880 Z" fill="#fff"/>' +
    "".join(line(f"M{512+x},{428-h/2} V{428+h/2}", PURPLE, 38) for x, h in bars), lin("a", "#8257F0", "#5A2CC0")))

# 4 Skyline = waveform, mirrored in the river.
H = [96, 176, 128, 236, 330, 0, 330, 200, 268, 140, 92]
body, W, G = "", 46, 24
x0 = 512 - (11 * W + 10 * G) / 2
for i, h in enumerate(H):
    x = x0 + i * (W + G) + W / 2
    if h == 0: continue
    body += line(f"M{x},{590-h+W/2} V{590-W/2}", CREAM, W) + line(f"M{x},{650+W/2} V{650+h*.42-W/2}" if h*.42 > W else f"M{x},{650+W/2} V{650+W/2}", CREAM, W, 'opacity=".34"')
body += f'<path d="M489,590 V270 H498 L512,150 L526,270 H535 V590 Z" fill="{YELLOW}" stroke="{YELLOW}" stroke-width="18" stroke-linejoin="round"/>' + line("M512,673 V820", YELLOW, W, 'opacity=".5"')
logos["04-miasto-z-dzwieku"] = ("Miasto z dźwięku", "Panorama jest falą głosu, odbitą w Wiśle", svg(bg("url(#a)") + body, lin("a", "#1D1650", "#E2525A", mid="#6B2F7F")))

# 5 The view from the seat.
clip = '<clipPath id="c"><rect x="188" y="206" width="648" height="528" rx="118"/></clipPath>'
logos["05-widok-z-okna"] = ("Widok z okna", "To, co widać z Twojego miejsca", svg(
    bg("url(#b)") + rr(156, 174, 712, 592, 146, CREAM) +
    '<g clip-path="url(#c)">' + '<rect x="188" y="206" width="648" height="528" fill="url(#a)"/>' + dot(668, 420, 78, "#FFF3C4") +
    f'<g transform="translate(424 700) scale(.86)"><path d="{PALACE}" fill="#5B2A86"/></g>' +
    '<path d="M188,734 V610 H262 V560 H336 V640 H560 V590 H640 V540 H706 V620 H770 V580 H836 V734 Z" fill="#371A5E"/>' + '</g>' +
    rr(156, 826, 712, 40, 20, YELLOW), lin("a", "#FF9E6D", "#FFD98A") + lin("b", "#E63946", "#C41E30") + clip))

# 6 The tram with headphones.
logos["06-tramwaj-w-sluchawkach"] = ("Tramwaj w słuchawkach", "Maskotka: słucha razem z Tobą", svg(
    bg(PURPLE) + line("M214,520 V470 A298,298 0 0 1 810,470 V520", YELLOW, 58) +
    rr(286, 262, 452, 560, 128, CREAM) + rr(330, 326, 364, 236, 66, INK) +
    line("M398,462 Q430,420 462,462", CREAM, 28) + line("M562,462 Q594,420 626,462", CREAM, 28) +
    line("M462,682 Q512,730 562,682", RED, 28) + dot(372, 660, 34, YELLOW) + dot(652, 660, 34, YELLOW) +
    rr(160, 470, 116, 224, 54, YELLOW) + rr(748, 470, 116, 224, 54, YELLOW)))

# 7 A ticket.
logos["07-bilet"] = ("Bilet", "Stary bilet, który się odtwarza", svg(
    bg("url(#a)") + '<g transform="rotate(-14 512 512)">' +
    f'<path d="M214,320 H810 A44,44 0 0 1 854,364 V448 A64,64 0 0 0 854,576 V660 A44,44 0 0 1 810,704 H214 A44,44 0 0 1 170,660 V576 A64,64 0 0 0 170,448 V364 A44,44 0 0 1 214,320 Z" fill="{CREAM}"/>' +
    f'<path d="M620,352 V676" stroke="#0E6B55" stroke-width="12" stroke-dasharray="2 34" stroke-linecap="round"/>' +
    f'<path d="M338,420 L510,512 L338,604 Z" fill="{RED}" stroke="{RED}" stroke-width="44" stroke-linejoin="round"/>' +
    "".join(rr(664, y, w, 26, 13, "#0E6B55") for y, w in ((416, 96), (470, 66), (524, 84), (578, 50))) + "</g>", lin("a", "#139A78", "#0B5C49")))

# 8 Rails running to a sun that sounds.
arcs = "".join(line(f"M{512-r},520 A{r},{r} 0 0 1 {512+r},520", YELLOW, 40, f'opacity="{o}"') for r, o in ((206, .95), (296, .6), (386, .32)))
ties = "".join(f'<path d="M{512-w},{y} H{512+w}" stroke="{CREAM}" stroke-width="{t}" opacity=".5"/>' for y, w, t in ((612, 82, 12), (668, 122, 18), (744, 178, 27), (848, 252, 40)))
logos["08-tory-do-slonca"] = ("Tory do słońca", "Tory, a nad nimi słońce i fale dźwięku", svg(
    bg("url(#a)") + f'<path d="M388,520 A124,124 0 0 1 636,520 Z" fill="{YELLOW}"/>' + arcs +
    ties + f'<path d="M484,548 L266,1024 H342 L502,548 Z M540,548 L758,1024 H682 L522,548 Z" fill="{CREAM}"/>', lin("a", "#141B45", "#2C2F7A")))

# 9 Quotation marks made of two map pins.
def pin(x, c): return (f'<g transform="translate({x} 420) rotate(24) scale(1.14)"><path d="M0,330 C-26,262 -158,158 -158,0 A158,158 0 0 1 158,0 C158,158 26,262 0,330 Z" fill="{c}"/><circle r="62" fill="{CREAM}"/></g>')
logos["09-cudzyslow"] = ("Cudzysłów", "Dwie pinezki tworzą cudzysłów", svg(bg(CREAM) + pin(352, RED) + pin(738, PURPLE)))

# 10 The pantograph: a diamond that touches the wire, and an eye that looks around.
rays = "".join(line(f"M{512+math.sin(a)*92:.0f},{246-math.cos(a)*92:.0f} L{512+math.sin(a)*l:.0f},{246-math.cos(a)*l:.0f}", YELLOW, 26) for a, l in ((-1.0, 150), (-.36, 172), (.36, 172), (1.0, 150)))
logos["10-pantograf"] = ("Pantograf", "Pantograf z iskrą na przewodzie, a zarazem oko", svg(
    bg("url(#a)") + '<path d="M0,246 H1024" stroke="#8FA3D8" stroke-width="18"/>' + rays +
    line("M330,306 Q352,274 396,274 H628 Q672,274 694,306", CREAM, 48) + f'<path d="M512,322 L792,566 L512,810 L232,566 Z" fill="none" stroke="{CREAM}" stroke-width="58" stroke-linejoin="round"/>' +
    dot(512, 566, 92, BLUE) + dot(512, 566, 92, "none", 'stroke="#fff" stroke-width="26"') + rr(352, 842, 320, 46, 23, CREAM), lin("a", "#26305F", "#12162F")))

if __name__ == "__main__":
    for key, (_, _, s) in logos.items():
        (HERE / f"{key}.svg").write_text(s)
        subprocess.run(["rsvg-convert", "-w", "1024", "-o", HERE / f"{key}.png", HERE / f"{key}.svg"], check=True)
