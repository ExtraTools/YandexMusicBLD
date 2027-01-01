"""Small static decoder shared by portable Linux & Windows. No image DLL search."""
import re
from .source_archive import source_archive

PACKAGE = 'libwebp-1.6.0'
SHA256 = 'e4ab7009bf0629fd11982d4c2aa83964cf244cffba7347ecd39019a9e38c4564'
URL = f'https://storage.googleapis.com/downloads.webmproject.org/releases/webp/{PACKAGE}.tar.gz'

def prepare(build):
    root = build / PACKAGE
    sources = []
    with source_archive(build,PACKAGE,URL,SHA256,'BLD_WEBP_ARCHIVE') as tar:
        for member in tar:
            name = member.name.removeprefix(PACKAGE+'/')
            if not member.isfile() or not (re.fullmatch(r'src/[a-z0-9_]+/[a-z0-9_]+\.h',name)
                     or name in ('COPYING','PATENTS','AUTHORS')
                     or re.fullmatch(r'src/dec/[a-z0-9_]+\.c',name)
                     or re.fullmatch(r'src/dsp/(alpha_processing|cpu|dec|dec_clip_tables|filters|lossless|rescaler|upsampling|yuv)(_sse2)?\.c',name)
                     or re.fullmatch(r'src/utils/(bit_reader_utils|color_cache_utils|filters_utils|huffman_utils|palette|quant_levels_dec_utils|rescaler_utils|random_utils|thread_utils|utils)\.c',name)):
                continue
            dst = root/name
            data = tar.extractfile(member).read()
            dst.parent.mkdir(exist_ok=True,parents=True)
            if not dst.exists() or dst.read_bytes()!=data:
                dst.write_bytes(data)
            if name.endswith('.c'):
                sources.append(dst)
    # Only the baseline x86-64 SSE2 decoder is linked. MSVC otherwise
    # advertises AVX2 initializers even on machines without AVX2.
    (root/'src/webp/config.h').write_text('#define WEBP_HAVE_SSE2 1\n')
    return root, sorted(sources)
