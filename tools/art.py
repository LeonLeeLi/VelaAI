"""用系统的 rsvg-convert 生成应用标志及手表小尺寸图标，无运行时依赖。"""
from pathlib import Path
from subprocess import run
from math import sin

root = Path(__file__).resolve().parents[1]
common = root / 'watch/src/common'
art = common / 'art'
art.mkdir(exist_ok=True, parents=True)

def render(path, size, source, box='0 0 24 24'):
    svg = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{box}">{source}</svg>'
    run(['rsvg-convert', '-w', str(size), '-o', str(path)], input=svg.encode(), check=True)

mark = '''<defs>
<linearGradient id="tail" x1="0" y1="0" x2="0.4" y2="1"><stop stop-color="#70efff"/><stop offset="1" stop-color="#1278ff"/></linearGradient>
<linearGradient id="lead" x1="0.2" y1="1" x2="1" y2="0.05"><stop stop-color="#229fff"/><stop offset=".62" stop-color="#86ecff"/><stop offset="1" stop-color="white"/></linearGradient>
</defs>
<path fill="url(#tail)" d="M4 26Q2 21 8 21H20Q30 21 35 32L54 70L47 87Q42 86 38 79Z"/>
<path fill="url(#lead)" d="M38 79Q42 83 47 72L60 43Q67 28 80 28H92Q96 28 94 33L67 82Q58 99 44 88Z"/>
<path fill="#f3fcff" d="M52 2 C55 15 57 17 71 20 C57 23 55 25 52 38 C49 25 47 23 33 20 C47 17 49 15 52 2Z"/>'''
bg = '''<defs><linearGradient id="shade" x1="0" y1="0" x2=".45" y2="1"><stop stop-color="#16478f"/><stop offset="1" stop-color="#051027"/></linearGradient></defs><rect width="100" height="100" rx="26" fill="url(#shade)"/>'''
logo = bg + '<g transform="translate(11,10) scale(.78)">' + mark + '</g>'
for path, size in [(root/'docs/icon.png',512),(common/'logo.png',192)]:
    render(path,size,logo,'0 0 100 100')
render(art/'mark.png',96,mark,'0 0 100 100')

icons = {
 'add':'M12 4v16M4 12h16',
 'history':'M2.5 11a9.5 9.5 0 1 1 2.8 7.7M2.5 5.5V11H8M12 7v5l3 2',
 'edit':'M14.5 5.5l4 4M3.5 20.5l1-5L16.3 3.7a2.8 2.8 0 0 1 4 4L8.5 19.5z',
 'settings':'M9.6 2.3h4.8l.7 2.5 2.2 1.3 2.5-.6 2.3 4-1.8 1.9v2.1l1.7 1.8-2.3 4-2.4-.7-2.2 1.2-.7 2.2H9.6l-.7-2.2-2.2-1.2-2.4.7-2.3-4 1.7-1.8v-2.1L2 9.5l2.3-4 2.4.6 2.2-1.3z M15.4 12.2a3.4 3.4 0 1 1-6.8 0 3.4 3.4 0 1 1 6.8 0',
 'next':'M9 5l7 7-7 7','back':'M15 5l-7 7 7 7','check':'M4 12l5 5L20 6',
 'phrases':'M13 2L4 14h7l-1 8 10-13h-8z','send':'M12 20V4M5 11l7-7 7 7',
 'delete':'M3 6h18M9 3h6M5 6l1 14h12l1-14M10 10v6M14 10v6',
 'sync':'M3 11a9 9 0 0 1 15.6-5L21 9M21 3v6h-6M21 13a9 9 0 0 1-15.6 5L3 15m0 6v-6h6',
 'phone':'M8 2h8q2 0 2 2v16q0 2-2 2H8q-2 0-2-2V4q0-2 2-2M11 18h2',
 'chat':'M20 13a7 7 0 0 1-7 7H5l1-3a8 8 0 1 1 14-4M8 11h8M8 14h4',
 'keyboard':'M4 5h16q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V7q0-2 2-2M6 9h.2M10 9h.2M14 9h.2M18 9h.2M6 12.3h.2M10 12.3h.2M14 12.3h.2M18 12.3h.2M9 15.6h6'
}
for name,d in icons.items():
    color={'delete':'#ff7e7e','next':'#9ea9c0','check':'#56bbff','sync':'#66c6ff','phone':'#78caff'}.get(name,'#ffffff')
    render(art/(name+'.png'),48,f'<path d="{d}" fill="none" stroke="{color}" stroke-width="1.95" stroke-linecap="round" stroke-linejoin="round"/>')
