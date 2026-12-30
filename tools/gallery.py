#!/usr/bin/env python3
"""Offline review of PNGs captured by the isolated emulator test suites."""
import base64
from pathlib import Path
import html
import struct
import argparse
from history import current_version

ROOT = Path(__file__).resolve().parents[1]
ITEMS = [
    ("cloud-home","Моя волна"),
    ("cloud-player","Плеер"),
    ("cloud-signal","Качество звука"),
    ("cloud-details","О треке"),
    ("cloud-collection","Коллекция"),
    ("cloud-likes","Мне нравится"),
    ("save-sheet","Скачивание треков"),
    ("track-menu","Меню трека"),
    ("cloud-search","Поиск"),
    ("cloud-artist","Исполнитель"),
    ("cloud-album","Альбом"),
    ("cloud-overview","Обзор"),
    ("imported","На устройстве"),
    ("download-quality","Качество загрузки"),
    ("speed","Скорость"),
    ("fade-time","Плавный переход"),
    ("timer","Таймер сна"),
    ("equalizer","Эквалайзер"),
    ("presets","Пресеты"),
    ("profile","Профиль"),
    ("settings","Настройки"),
    ("opt","Оптимизация"),
    ("storage","Память и кэш"),
    ("journal","Журнал событий"),
    ("journal-issues","Проблемы"),
    ("cloud-nav","Нижняя панель"),
    ("updates-dark","Обновления"),
    ("updates-light","Светлая тема"),
    ("player-landscape","Плеер в альбомном режиме"),
    ("home","Первый запуск"),
]

def data(path):
    return base64.b64encode(path.read_bytes()).decode()

def generate(screens, out, draft=False):
    sections=[]; nav=[]; options=[]
    for name,title in ITEMS:
        path=screens/(name+".png")
        if draft and not path.is_file():continue
        head=path.read_bytes()[:24]
        if head[:8]!=b"\x89PNG\r\n\x1a\n":raise ValueError(path)
        w,h=struct.unpack(">II", head[16:24])
        idx=len(sections)+1
        title=html.escape(title)
        nav.append(f'<a href="#{name}"><small>{idx:02d}</small> {title}</a>')
        options.append(f'<option value="{name}">{idx:02d}　{title}</option>')
        sections.append(f'<figure id="{name}" role="group" aria-label="{idx}. {title}"><img width="{w}" height="{h}" alt="{title}" src="data:image/png;base64,{data(path)}"><figcaption>{title}</figcaption></figure>')
    if not sections:raise ValueError("No screenshots")
    result=(PAGE.replace("@version",current_version()[0]).replace("@icon",data(ROOT/"android/res/drawable-nodpi/bld_sun.webp"))
        .replace("@font",data(ROOT/"android/assets/Manrope.ttf"))
        .replace("@list","".join(nav)).replace("@options","".join(options))
        .replace("@screens","".join(sections)).replace("@total",str(len(sections))))
    out.write_text(result,encoding="utf-8")
    print(f'{len(sections)} Android screenshots · {out.stat().st_size:,} bytes')

PAGE="""<!doctype html>
<html lang="ru">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="color-scheme" content="dark">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline';style-src 'unsafe-inline'; font-src data:;img-src data:">
<title>YandexMusicBLD · @version</title>
<style>
@font-face{font-family:Manrope;src:url(data:font/ttf;base64,@font) format('truetype');font-weight:300 800;font-display:swap}
:root{color:#faf7f8;background:#080608;font:550 16px Manrope,sans-serif;--red:#ff3856;--grey:#ada3ad;--rule:#ffffff12;--max:1150px}
*{box-sizing:border-box}body{margin:0}a,button,select{color:inherit;text-decoration:none;font:inherit;cursor:pointer}
a,button,select,figure{-webkit-tap-highlight-color:transparent}
button,select{background:#ffffff08;border:1px solid var(--rule)}
button{display:grid;place-items:center;width:44px;height:44px;border-radius:50%}
button:active{transform:scale(.94)}
button:hover,nav a:hover{background:#ffffff16}
:focus-visible{outline:2px solid #ff6079;outline-offset:-2px}
body{background:radial-gradient(ellipse at 68% 50%,#36061262,transparent 58%)}
main{width:min(100%,var(--max));margin:auto;height:100vh;height:100dvh;display:grid;grid-template-areas:"head head" "rail stage" "foot foot";grid-template-rows:auto minmax(0,1fr) auto;grid-template-columns:306px minmax(0,1fr);padding:0 34px}
header,footer{display:flex;align-items:center;gap:12px}
header{grid-area:head;padding:20px 0;border-bottom:1px solid var(--rule)}
header img{width:37px;height:37px;border-radius:11px}
h1{font-size:21px;letter-spacing:-.7px;margin:0;font-weight:800}
header b{font-size:13px;font-weight:760;margin-left:auto;letter-spacing:.04em;color:#ff6078}
nav{grid-area:rail;height:100%;overflow:auto;scrollbar-width:thin;scrollbar-color:#62525c transparent;padding:16px 15px 16px 0}
nav a{display:flex;align-items:center;gap:16px;min-height:43px;padding:8px 14px;border-radius:13px;font-size:15px;letter-spacing:-.2px;font-weight:650}
nav small{min-width:17px;font-size:11px;color:#8f818c;font-variant-numeric:tabular-nums}
nav a[aria-current=true]{background:#ff204127;color:#ff657c}
nav a[aria-current=true] small{color:#ff657c}
section{grid-area:stage;display:flex;overflow-x:auto;overflow-y:hidden;scroll-snap-type:x mandatory;overscroll-behavior-x:contain;scrollbar-width:none;scroll-behavior:smooth;min-width:0}
section::-webkit-scrollbar{display:none}
figure{height:100%;width:100%;flex-shrink:0;scroll-snap-align:start;scroll-snap-stop:always;margin:0;display:grid;min-width:0;grid-template-rows:minmax(0,1fr) auto;justify-items:center;align-items:center;gap:12px;padding:21px}
figure img{height:auto;max-height:100%;max-width:100%;width:auto;display:block;border-radius:clamp(12px,3.8vh,38px);box-shadow:0 0 0 1px #ffffff1f, 0 18px 34px #00000052}
figcaption{font-size:15px;font-weight:700;color:#e8dce2}
footer{grid-area:foot;border-top:1px solid var(--rule);padding:14px 0 16px}
footer span{font-size:12px;color:var(--grey);margin-right:auto}
footer label{display:none}
output{font-size:13px;letter-spacing:1px;font-weight:700;font-variant-numeric:tabular-nums;padding:0 6px}
button svg{width:19px;height:19px;fill:none;stroke:currentColor;stroke-width:2;stroke-linecap:round;stroke-linejoin:round}
#next{background:#f41a40;border:0}
@media (max-width:760px),(max-height:505px){
main{grid-template-areas:"head" "stage" "foot";grid-template-columns:minmax(0,1fr);padding:0}
header{padding:calc(10px + env(safe-area-inset-top)) 15px 10px;gap:9px}
header img{width:29px;height:29px;border-radius:9px}
h1{font-size:17px;letter-spacing:-.4px}header b{font-size:12px}
nav,output,figcaption{display:none}
figure{padding:10px 12px;gap:0;grid-template-rows:minmax(0,1fr)}
footer{display:grid;grid-template-areas:"prev pick next" "notice notice notice";grid-template-columns:44px minmax(0,1fr) 44px;gap:6px 10px;padding:9px 14px calc(7px + env(safe-area-inset-bottom))}
#prev{grid-area:prev}#next{grid-area:next}
footer span{grid-area:notice;margin:0;justify-self:center;text-align:center;font-size:11px}
footer label{display:block;min-width:0;grid-area:pick}
select{appearance:none;display:block;max-width:100%;height:44px;width:100%;padding:0 22px 0 11px;text-align:center;border-radius:16px;font-weight:750;font-size:14px;text-overflow:ellipsis}
label{position:relative}label:after{content:"";position:absolute;right:13px;top:17px;width:6px;height:6px;border:solid currentColor;border-width:0 1.6px 1.6px 0;transform:rotate(45deg);pointer-events:none}
}
@media(max-height:505px){header{display:none}main{grid-template-areas:"stage" "foot";grid-template-rows:minmax(0,1fr) auto}footer{margin:auto;min-width:min(100vw,390px);padding:4px 12px}footer span{display:none}figure{padding:6px 12px}}
@media(prefers-reduced-motion:reduce){section{scroll-behavior:auto}button:active{transform:none}}
</style>
<noscript><style>footer button,footer label{display:none}footer{display:flex;justify-content:center}figcaption{display:block}figure{grid-template-rows:minmax(0,1fr) auto;gap:5px}</style></noscript>
<main>
<header><img alt="" src="data:image/webp;base64,@icon"><h1>YandexMusicBLD</h1><b>Alpha @version</b></header>
<nav aria-label="Экраны">@list</nav>
<section aria-label="Снимки приложения" tabindex="0">@screens</section>
<footer><span>Android · снимки с эмулятора · тестовые данные</span>
<button id="prev" aria-label="Предыдущий экран"><svg viewBox="0 0 24 24"><path d="M20 12H4m7-7-7 7 7 7"/></svg></button>
<output aria-live="polite">01 / @total</output>
<label><select aria-label="Выбрать экран">@options</select></label>
<button id="next" aria-label="Следующий экран"><svg viewBox="0 0 24 24"><path d="M4 12h16m-7-7 7 7-7 7"/></svg></button>
</footer></main>
<script>
const grid=document.querySelector('section'), pages=[...grid.children], menu=[...document.querySelectorAll('nav a')], pick=document.querySelector('select');
let current=0, frame;
function show(i){
  if (i<0||i>=pages.length)return;
  current=i;
  pick.selectedIndex=i;
  document.querySelector('output').textContent=String(i+1).padStart(2,'0')+' / '+pages.length;
  menu.forEach((a,j)=>a.setAttribute('aria-current',j===i?'true':'false'));
  const r=menu[i], rail=r.parentElement;
  if(r.offsetHeight){
    const top=r.getBoundingClientRect().top-rail.getBoundingClientRect().top;
    if(top<0)rail.scrollTop+=top-8;
    if(top+r.offsetHeight>rail.clientHeight)rail.scrollTop+=top+r.offsetHeight-rail.clientHeight+8;
  }
}
function go(i){i=(i+pages.length)%pages.length;grid.scrollTo({left:i*grid.clientWidth});}
grid.addEventListener('scroll',()=>{cancelAnimationFrame(frame);frame=requestAnimationFrame(()=>show(Math.round(grid.scrollLeft/grid.clientWidth)))},{passive:true});
menu.forEach((a,j)=>a.addEventListener('click',e=>{e.preventDefault();go(j)}));
pick.onchange=()=>go(pick.selectedIndex);
document.querySelector('#prev').onclick=()=>go(current-1);
document.querySelector('#next').onclick=()=>go(current+1);
addEventListener('keydown',e=>{if(e.target===pick)return;
if(e.key==='ArrowRight'||e.key==='ArrowLeft'){e.preventDefault();go(current+(e.key==='ArrowRight'?1:-1));}});
addEventListener('resize',()=>{grid.scrollTo({left:current*grid.clientWidth,behavior:'instant'})});
show(0);
</script>
</html>
"""
if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("--screens",type=Path,default=ROOT/"build/screens")
    p.add_argument("--out",type=Path,default=ROOT/f"build/YandexMusicBLD-{current_version()[0]}.html")
    p.add_argument("--draft",action="store_true")
    args=p.parse_args()
    generate(args.screens,args.out,args.draft)

