"""VisitLog tech-stack architecture (same style as make_search_flow.py, transparent background).

Usage: python -I make_architecture.py <simple-icons-dir> <out.svg>
Icons are Simple Icons SVGs (CC0). AWS, OpenAI and Open-Meteo have no Simple Icons entry and are drawn as
small text badges.
"""
import re
import sys
from pathlib import Path
from xml.sax.saxutils import escape

ICONS = Path(sys.argv[1])
OUT = Path(sys.argv[2])
W, H = 1720, 740
FONT = "'Segoe UI','Malgun Gothic','Apple SD Gothic Neo',sans-serif"
INK = "#0F172A"
SUB = "#64748B"
EDGE = "#475569"
SOFT = "#94A3B8"
BORDER = "#CBD5E1"
BW, BH = 254, 84
L, R = -44, 44
BELOW = 66  # logo bottom plus its name

parts = []


def text(x, y, s, size=15, weight=500, color=INK, anchor="start"):
    parts.append(f'<text x="{x}" y="{y}" text-anchor="{anchor}" font-family="{FONT}" font-size="{size}" '
                 f'font-weight="{weight}" fill="{color}">{escape(s)}</text>')


def logo(name, x, y, size):
    raw = (ICONS / f"{name}.svg").read_text(encoding="utf-8")
    fill = re.search(r'fill="([^"]+)"', raw).group(1)
    paths = "".join(f'<path d="{d}"/>' for d in re.findall(r'<path d="([^"]+)"', raw))
    parts.append(f'<g transform="translate({x},{y}) scale({size / 24:.4f})" fill="{fill}">{paths}</g>')


def badge(label, bg, fg):
    def draw(x, y, size):
        parts.append(f'<rect x="{x}" y="{y}" width="{size}" height="{size}" rx="7" fill="{bg}"/>')
        fs = size * (0.40 if len(label) <= 3 else 0.27)
        text(x + size / 2, y + size / 2 + fs * 0.36, label, round(fs, 1), 800, fg, "middle")
    return draw


def box(cx, cy, title, subtitle=None, icon=None, draw_icon=None):
    """Logo with the technology name under it (no box). The subtitle is not drawn."""
    size = 58
    if icon:
        logo(icon, cx - size / 2, cy - size / 2, size)
    else:
        draw_icon(cx - size / 2, cy - size / 2, size)
    text(cx, cy + size / 2 + 26, title, 17, 700, INK, "middle")


def edge(points, label=None, at=None, color=EDGE, dash=None, anchor="middle"):
    d = " ".join(("M" if i == 0 else "L") + f"{px},{py}" for i, (px, py) in enumerate(points))
    da = f' stroke-dasharray="{dash}"' if dash else ""
    marker = "arrow-soft" if color == SOFT else "arrow"
    parts.append(f'<path d="{d}" fill="none" stroke="{color}" stroke-width="1.8"{da} stroke-linejoin="round" '
                 f'marker-end="url(#{marker})"/>')
    if label:
        text(at[0], at[1], label, 13, 600, SUB, anchor)


# ------------------------------------------------------------------ CI/CD
y0 = 70
box(170, y0, "GitHub", "Repository · PR", icon="github")
box(530, y0, "CI", "Actions · JDK 21 · Node 24", icon="githubactions")
box(890, y0, "CD", "Actions · Docker Buildx", icon="githubactions")
box(1250, y0, "GHCR", "Container Registry", icon="github")
edge([(170 + R, y0), (530 + L - 4, y0)], "PR · push", (350, y0 - 12))
edge([(530 + R, y0), (890 + L - 4, y0)], "on success", (710, y0 - 12))
edge([(890 + R, y0), (1250 + L - 4, y0)], "push image", (1070, y0 - 12))

# ------------------------------------------------------------------ EC2 boundary
ex, ey, ew, eh = 390, 250, 870, 468
parts.append(f'<rect x="{ex}" y="{ey}" width="{ew}" height="{eh}" rx="12" fill="none" stroke="{SOFT}" '
             f'stroke-width="1.4"/>')
badge("AWS", "#FF9900", "#232F3E")(ex + 20, ey + 18, 30)
text(ex + 62, ey + 39, "AWS EC2 · Docker Compose", 15, 700, "#334155")
edge([(1250, y0 + BELOW), (1250, 190), (1080, 190), (1080, ey - 4)], "SSH · pull", (1165, 182))

y1, y2 = 420, 640
box(170, y1, "Vue 3", "TypeScript · Vite", icon="vuedotjs")
box(575, y1, "Nginx", "정적 파일 · /api 프록시", icon="nginx")
box(1000, y1, "Spring Boot · Java 21", "Java 21 · REST API · 워커", icon="springboot")
box(1000, y2, "MySQL 8.4 · Flyway", "Flyway 마이그레이션", icon="mysql")
box(575, y2, "Photo Volume", "원본 · 썸네일", icon="docker")

edge([(170 + R, y1), (575 + L - 4, y1)], "HTTP", (350, y1 - 12))
edge([(575 + R, y1), (1000 + L - 4, y1)], "/api", (787, y1 - 12))
edge([(1000, y1 + BELOW), (1000, y2 - 40)], "JDBC", (1012, (y1 + y2) / 2 + 20), anchor="start")
edge([(1000 + L, y1 + 30), (787, y1 + 30), (787, y2), (575 + R + 4, y2)], "files", (800, y2 - 60), anchor="start")

# ------------------------------------------------------------------ external APIs
xc, bus = 1520, 1330
ext = [
    (300, "Gemini", "SSAFY GMS · 검색 · 일기", dict(icon="googlegemini")),
    (420, "Kakao Local", "장소 검색", dict(icon="kakao")),
    (540, "Open-Meteo", "날씨", dict(draw_icon=badge("Meteo", "#2B6CB0", "#FFFFFF"))),
    (660, "OpenAI · Places", "선택 연동", dict(draw_icon=badge("AI", "#111827", "#FFFFFF"))),
]
for y, title, sub, kw in ext:
    box(xc, y, title, sub, **kw)
    if y != y1:
        parts.append(f'<path d="M{bus},{y} L{xc + L - 4},{y}" fill="none" stroke="{EDGE}" stroke-width="1.8" '
                     f'marker-end="url(#arrow)"/>')
parts.append(f'<path d="M{bus},{ext[0][0]} L{bus},{ext[-1][0]}" fill="none" stroke="{EDGE}" stroke-width="1.8"/>')
edge([(1000 + R, y1), (xc + L - 4, y1)], "HTTPS", (1190, y1 - 12))

svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">'
       '<defs>'
       '<marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" markerHeight="8" orient="auto">'
       f'<path d="M0,1 L9,5 L0,9 z" fill="{EDGE}"/></marker>'
       '<marker id="arrow-soft" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" markerHeight="8" orient="auto">'
       f'<path d="M0,1 L9,5 L0,9 z" fill="{SOFT}"/></marker>'
       '</defs>' + "".join(parts) + "</svg>")
OUT.write_text(svg, encoding="utf-8")
print("wrote", OUT)
