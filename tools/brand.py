#!/usr/bin/env python3
"""Regenerate the project artwork for GitHub. Requires fontTools only."""
from pathlib import Path
import math
import xml.etree.ElementTree as ET
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.varLib.instancer import instantiateVariableFont

ROOT = Path(__file__).resolve().parents[1]
FONT = TTFont(ROOT / "android/assets/Manrope.ttf")
VERSION = ET.parse(ROOT / "android/AndroidManifest.xml").getroot().get(
    "{http://schemas.android.com/apk/res/android}versionName")
FACES = {}

def fmt(v):
    return str(round(v,1)).removesuffix(".0")

def face(weight):
    if weight not in FACES:
        FACES[weight] = instantiateVariableFont(FONT, {"wght":weight})
    return FACES[weight]

def word(caption, x, y, size, color, weight=800, spacing=-.04):
    f=face(weight)
    glyphs=f.getGlyphSet()
    cmap=f.getBestCmap()
    scale=size/f["head"].unitsPerEm
    points=[]
    for ch in caption:
        g=glyphs[cmap[ord(ch)]]
        pen=SVGPathPen(glyphs,ntos=fmt)
        g.draw(TransformPen(pen,(scale,0,0,-scale,x,y)))
        points.append(pen.getCommands())
        x+=g.width*scale+size*spacing
    return f'  <path fill="{color}" d="{"".join(points)}"/>',x

def svg(name,title,content,width=1000,height=226):
    text=f'''<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img" aria-labelledby="title">
  <title id="title">{title}</title>
{content}
</svg>
'''
    ET.fromstring(text)
    (ROOT/"docs"/(name+".svg")).write_text(text,encoding="utf-8")

def header():
    weave=[]
    for i in range(24):
        d=f'M360 {240-i*3} C555 {124+i*6} 610 {-68+i*8} 800 {49+i*8} S985 {115-i*11} 1092 {14-i*4}'
        weave.append(f'      <path d="{d}" opacity="{(.17+.11*math.sin(i*.27)):.2f}"/>')
    mark='M121 71C104 87 101 149 73 149C50 149 43 118 56 94C69 70 95 78 102 111C108 139 112 149 128 147'
    name,x=word('YandexMusic',152,137,64,'#fff',spacing=-.037)
    suffix,x=word('BLD',x+3,137,64,'#ff334d',spacing=-.044)
    size=99
    while True:
        number,y=word(VERSION[:-1],0,149,size,'#fff5ee')
        end,z=word(VERSION[-1],y,149,size,'#ff344f')
        if 964-z>x+32 or size<=62: break
        size-=1
    mesh='\n'.join(weave)
    svg('header','YandexMusicBLD '+VERSION+' · Alpha',f'''  <defs>
    <clipPath id="frame"><rect width="1000" height="226" rx="28"/></clipPath>
    <radialGradient id="red">
      <stop stop-color="#ff4e42"/><stop offset=".29" stop-color="#df0733"/>
      <stop offset=".62" stop-color="#740d29" stop-opacity=".85"/><stop offset="1" stop-color="#300314" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="metal" x1="0" x2="0.76" y1="0" y2="1">
      <stop stop-color="#fff"/><stop offset=".16" stop-color="#ff4a42"/><stop offset=".28" stop-color="#fff"/>
      <stop offset=".45" stop-color="#ff2438"/><stop offset=".65" stop-color="#42051a"/>
      <stop offset=".84" stop-color="#ffe2cb"/><stop offset="1" stop-color="#ff1843"/>
    </linearGradient>
    <linearGradient id="wire"><stop stop-color="#fa0020" stop-opacity="0"/>
      <stop offset=".28" stop-color="#fb0531"/><stop offset=".46" stop-color="#ff6f54"/>
      <stop offset=".71" stop-color="#e50f52"/><stop offset="1" stop-color="#ff8191"/>
    </linearGradient>
  </defs>
  <g clip-path="url(#frame)">
    <rect width="1000" height="226" fill="#0c0b10"/>
    <ellipse cx="971" cy="-44" rx="305" ry="263" fill="url(#red)"/>
    <ellipse cx="628" cy="265" rx="306" ry="199" fill="url(#red)" opacity=".84"/>
    <ellipse cx="54" cy="90" rx="168" ry="160" fill="url(#red)" opacity=".32"/>
    <g fill="none" stroke="url(#wire)" stroke-width="1.7">{mesh}
    </g>
    <g stroke-linecap="round" fill="none" stroke-linejoin="round">
      <path d="{mark}" stroke="#ff183f" stroke-width="24" opacity=".14"/>
      <path d="{mark}" stroke="url(#metal)" stroke-width="17"/>
      <path d="{mark}" stroke="#63000b" stroke-width="13"/>
      <path d="{mark}" stroke="url(#metal)" stroke-width="11"/>
      <path d="{mark}" stroke="#fff1e0" transform="translate(-1 -2)" stroke-width="2.7"/>
      <path d="M121 71 Q108 94 99 118" stroke="url(#metal)" stroke-width="11"/>
      <path d="M120 69 Q107 92 98 116" stroke="#fff" stroke-width="3"/>
    </g>
  {name}
  {suffix}
    <g transform="translate({fmt(961-z)} 0)">
    {number}
    {end}
    </g>
  </g>''')

def downloads():
    app,_=word("Скачать BLD",111,59,32,"#101014",spacing=-.021)
    line,_=word("Android 8+   ·   APK   ·   ARM64",112,89,18,"#3d3204",weight=700,spacing=.002)
    svg("download-android","Скачать YandexMusicBLD для Android 8+ · APK · ARM64",f'''  <rect x="1" y="1" width="488" height="124" rx="26" fill="#ffea00" stroke="#ffdf00" stroke-width="2"/>
  <g transform="translate(0 6)" fill="#101014">
    <path d="M27 68a32 32 0 0 1 64 0Z"/>
    <path d="M43 40L36 28M75 40l7-12" stroke-linecap="round" stroke="#101014" stroke-width="4"/>
    <circle cx="45" cy="55" r="3.1" fill="#ffea00"/><circle cx="73" cy="55" r="3.1" fill="#ffea00"/>
    <rect x="27" y="74" width="64" height="8" rx="4"/>
  </g>
{app}
{line}
  <path d="M433 40V78M416 61L433 78 450 61M412 90H454" stroke="#101014" fill="none" stroke-width="5.6" stroke-linejoin="round" stroke-linecap="round"/>''',490,126)
    app,_=word("YandexMusicRS",110,59,31,"#fbfbff",spacing=-.036)
    line,_=word("Стабильная версия",111,90,19,"#bbbcc7",weight=640,spacing=.003)
    svg("stable","Стабильная версия YandexMusicRS",f'''  <rect x="1" y="1" width="488" height="124" rx="26" fill="#19191f" stroke="#303039" stroke-width="2"/>
  <circle cx="59" cy="63" r="32" fill="#ffea00"/>
  <path d="M43 59V67 M51 52V74 M59 47V79 M67 55V71 M75 59V67" stroke="#101014" stroke-width="5" stroke-linecap="round"/>
{app}
{line}
  <path d="M417 79L449 47M420 47H449V76" stroke="#fbfbff" fill="none" stroke-width="5" stroke-linejoin="round" stroke-linecap="round"/>''',490,126)

if __name__=="__main__":
    header()
    downloads()
