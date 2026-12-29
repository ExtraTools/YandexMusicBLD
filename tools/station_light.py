"""Generate the shared lighting lookup for RS wave cards (no source artwork)."""
from math import hypot, exp
from pathlib import Path
import zlib, struct

density = 1.5
width, height = int(134 * density), int(160 * density)
radius = width * .5


def clamp(a):
    return min(1., max(0., a))


def mask(x, y):
    dx = x - radius
    if y >= radius:
        dist, nx, ny = radius - abs(dx), (1 if dx >= 0 else -1), 0
    else:
        length = max(.001, hypot(dx, y-radius))
        dist, nx, ny = radius-length, dx/length, (y-radius)/length
    edge = clamp((dist+.5)/(1+10*density*max(0., -nx)))
    if edge <= 0:
        return bytes(4)
    rim = max(0., .6*nx-.8*ny) * exp(-dist/(2*density))
    light = .15+.55*x/width+.35*rim
    start = 1-clamp((y/density-15)/140)
    alpha = edge * start * start * (3-2*start)
    return bytes((round(255*clamp(light)), round(255*clamp(rim)), 0, int(255*alpha)))


def chunk(tag, data):
    return struct.pack('>I', len(data))+tag+data+struct.pack('>I', zlib.crc32(tag+data))


if __name__ == '__main__':
    data = b''.join(b'\0'+b''.join(mask(x+.5, y+.5) for x in range(width)) for y in range(height))
    png = (b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR', struct.pack('>IIBBBBB',width,height,8,6,0,0,0))
           +chunk(b'IDAT', zlib.compress(data, 9))+chunk(b'IEND', b''))
    output = Path(__file__).resolve().parents[1]/'android/res/drawable-nodpi/station_light.png'
    output.parent.mkdir(exist_ok=True)
    output.write_bytes(png)
