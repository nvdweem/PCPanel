#!/usr/bin/env python3
"""Draws the letters and icons that TemplatePicture (device/provider/midi/template) puts in a picture of a MIDI template.

Writes src/main/resources/agent/picture/glyphs.png (white on black, one cell per glyph) and glyphs.json (which cell holds
what, and how far each letter of the proportional font moves on, in ems). Needs Pillow, Google Chrome and the IBM Plex
fonts of the UI. Run it from the repository's root after changing the icons the template builder offers.
"""
import json
import pathlib
import re
import subprocess
import tempfile

from PIL import Image, ImageDraw, ImageFont

FONTS = pathlib.Path('/usr/share/fonts/truetype/ibm-plex')
WEB = pathlib.Path('src/main/webui/src/app')
OUT = pathlib.Path('src/main/resources/agent/picture')
SIZE, CELL, COLUMNS = 32, 40, 20
CHARACTERS = [chr(c) for c in range(33, 127)] + list('°·×±–—…←→↑↓▲▼◀▶■●ÄÖÜäöüßéèêëçñ')


def drawable(font, char):
    """Whether the font has this character, rather than its box for a missing one."""
    return font.getmask(char).getbbox() is not None and bytes(font.getmask(char)) != bytes(font.getmask('\uffff'))


def letters(name):
    font = ImageFont.truetype(FONTS / name, SIZE)
    cells, advances = [], {}
    for char in CHARACTERS:
        if not drawable(font, char):
            continue
        cell = Image.new('L', (CELL, CELL))
        ImageDraw.Draw(cell).text((4, 32), char, font=font, fill=255, anchor='ls')
        cells.append((char, cell))
        advances[char] = round(font.getlength(char) / SIZE, 3)
    advances[' '] = round(font.getlength(' ') / SIZE, 3)
    return cells, advances


def icons():
    builder = (WEB / 'pages/template-builder/template-builder.component.ts').read_text()
    offered = re.findall(r"\['([a-z0-9-]+)', '", builder.split('const TEMPLATE_ICONS')[1].split('];')[0])
    shapes = dict(re.findall(r"^\s*'([a-z0-9-]+)':\s*'(.*)',?\s*$", (WEB / 'ui/icon/icon.component.ts').read_text(), re.M))
    svgs = ''.join(f'<svg style="position:absolute;top:0;left:{i * CELL}px" width="{CELL}" height="{CELL}" viewBox="0 0 24 24" fill="none" '
                   f'stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">{shapes[name]}</svg>' for i, name in enumerate(offered))
    with tempfile.TemporaryDirectory() as folder:
        page, shot = pathlib.Path(folder, 'icons.html'), pathlib.Path(folder, 'icons.png')
        page.write_text(f'<body style="margin:0;background:#000">{svgs}')
        subprocess.run(['google-chrome', '--headless', '--no-sandbox', '--hide-scrollbars', f'--user-data-dir={folder}/chrome', f'--screenshot={shot}',
                        f'--window-size={CELL * len(offered)},{CELL + 200}', page.as_uri()], check=True, capture_output=True)
        drawn = Image.open(shot).convert('L')
        return [(name, drawn.crop((i * CELL, 0, (i + 1) * CELL, CELL))) for i, name in enumerate(offered)]


def main():
    sans, sans_advances = letters('IBMPlexSans-Regular.ttf')
    mono, mono_advances = letters('IBMPlexMono-Regular.ttf')
    groups = {'sans': sans, 'mono': mono, 'icons': icons()}
    total = sum(len(g) for g in groups.values())
    sheet = Image.new('L', (COLUMNS * CELL, -(-total // COLUMNS) * CELL))
    index, at = {'size': SIZE, 'cell': CELL, 'advances': {'sans': sans_advances, 'mono': mono_advances}}, 0
    for group, cells in groups.items():
        index[group] = {}
        for name, cell in cells:
            sheet.paste(cell, (at % COLUMNS * CELL, at // COLUMNS * CELL))
            index[group][name] = at
            at += 1
    OUT.mkdir(parents=True, exist_ok=True)
    sheet.save(OUT / 'glyphs.png', optimize=True)
    (OUT / 'glyphs.json').write_text(json.dumps(index, ensure_ascii=False, separators=(',', ':')) + '\n')
    print(f'{total} glyphs: {", ".join(f"{len(g)} {n}" for n, g in groups.items())}')


main()
