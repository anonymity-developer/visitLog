"""VisitLog AI search architecture (swimlane style, transparent background).

Usage: python -I make_search_flow.py <simple-icons-dir> <out.svg>
"""
import re
import sys
from pathlib import Path
from xml.sax.saxutils import escape

ICONS = Path(sys.argv[1])
OUT = Path(sys.argv[2])
W, H = 1700, 860
FONT = "'Segoe UI','Malgun Gothic','Apple SD Gothic Neo',sans-serif"
INK = "#0F172A"
SUB = "#64748B"
EDGE = "#475569"
SOFT = "#94A3B8"
BORDER = "#CBD5E1"
LANE = "#F8FAFC"
ACCENT = "#2563EB"
BW, BH = 254, 84

parts = []


def text(x, y, s, size=15, weight=500, color=INK, anchor="start", halo=None):
    h = f' paint-order="stroke" stroke="{halo}" stroke-width="7" stroke-linejoin="round"' if halo else ""
    parts.append(f'<text x="{x}" y="{y}" text-anchor="{anchor}" font-family="{FONT}" font-size="{size}" '
                 f'font-weight="{weight}" fill="{color}"{h}>{escape(s)}</text>')


def logo(name, x, y, size):
    raw = (ICONS / f"{name}.svg").read_text(encoding="utf-8")
    fill = re.search(r'fill="([^"]+)"', raw).group(1)
    paths = "".join(f'<path d="{d}"/>' for d in re.findall(r'<path d="([^"]+)"', raw))
    parts.append(f'<g transform="translate({x},{y}) scale({size / 24:.4f})" fill="{fill}">{paths}</g>')


def photo_icon(x, y, size):
    s = size
    parts.append(f'<g fill="none" stroke="{EDGE}" stroke-width="2" stroke-linejoin="round" stroke-linecap="round">'
                 f'<rect x="{x + 1}" y="{y + 4}" width="{s - 2}" height="{s - 8}" rx="4"/>'
                 f'<circle cx="{x + s * 0.34}" cy="{y + s * 0.38}" r="{s * 0.09:.1f}"/>'
                 f'<path d="M{x + 3},{y + s - 8} L{x + s * 0.42},{y + s * 0.55} L{x + s * 0.62},{y + s * 0.72} '
                 f'L{x + s * 0.76},{y + s * 0.6} L{x + s - 3},{y + s - 8}"/></g>')


def box(cx, cy, title, subtitle, icon=None, draw_icon=None):
    x, y = cx - BW / 2, cy - BH / 2
    parts.append(f'<rect x="{x}" y="{y}" width="{BW}" height="{BH}" rx="10" fill="#FFFFFF" stroke="{BORDER}" '
                 f'stroke-width="1.4"/>')
    if icon:
        logo(icon, x + 18, cy - 17, 34)
    elif draw_icon:
        draw_icon(x + 18, cy - 17, 34)
    text(x + 66, cy - 4, title, 17, 700)
    text(x + 66, cy + 19, subtitle, 13.5, 500, SUB)


def lane(y, h, label):
    """Lanes are not drawn: the diagram sits on a transparent background."""
    return
    parts.append(f'<rect x="20" y="{y}" width="{W - 40}" height="{h}" rx="12" fill="{LANE}" stroke="#E2E8F0" '
                 f'stroke-width="1.2"/>')
    parts.append(f'<path d="M20,{y + 12} a12,12 0 0 1 12,-12 h40 v{h} h-40 a12,12 0 0 1 -12,-12 z" fill="#EEF2F7"/>')
    parts.append(f'<line x1="72" y1="{y}" x2="72" y2="{y + h}" stroke="#E2E8F0" stroke-width="1.2"/>')
    cy = y + h / 2
    parts.append(f'<text x="46" y="{cy}" transform="rotate(-90 46 {cy})" text-anchor="middle" '
                 f'dominant-baseline="middle" font-family="{FONT}" font-size="17" font-weight="700" fill="#475569" '
                 f'letter-spacing="4">{escape(label)}</text>')


def edge(points, label=None, at=None, color=EDGE, dash=None, anchor="middle"):
    d = " ".join(("M" if i == 0 else "L") + f"{px},{py}" for i, (px, py) in enumerate(points))
    da = f' stroke-dasharray="{dash}"' if dash else ""
    marker = "arrow-soft" if color == SOFT else "arrow"
    parts.append(f'<path d="{d}" fill="none" stroke="{color}" stroke-width="1.8"{da} stroke-linejoin="round" '
                 f'marker-end="url(#{marker})"/>')
    if label:
        text(at[0], at[1], label, 13, 600, SUB, anchor)


L, R = -BW / 2, BW / 2

# ------------------------------------------------------------------ lane 1: indexing
lane(20, 320, "INDEX")
y1 = 180
box(250, y1, "Visit Confirm", "기록 확정 · 장소·메모 수정", draw_icon=photo_icon)
box(620, y1, "Index Worker", "visit_tagging · 5초에 1건", icon="springboot")
box(1035, 100, "Gemini 3.8 Flash", "숨은 태그 · 설명", icon="googlegemini")
box(1035, 260, "Gemini Embedding 2", "768차원 벡터", icon="googlegemini")
box(1420, y1, "MySQL", "search_tag · search_doc", icon="mysql")

edge([(250 + R, y1), (620 + L - 4, y1)], "same tx → queue", (435, y1 - 12))
edge([(620 + R, y1), (770, y1), (770, 100), (1035 + L - 4, 100)], "thumbnail + text", (900, 88), anchor="end")
edge([(770, y1), (770, 260), (1035 + L - 4, 260)], "tags + text", (900, 248), anchor="end")
edge([(770, y1), (1420 + L - 4, y1)], "save", (1215, y1 - 12))

# ------------------------------------------------------------------ lane 2: search
lane(360, 520, "SEARCH")
y2 = 640
box(250, y2, "Search", "Vue 3 · /search · 2단계 요청", icon="vuedotjs")
box(620, y2, "Search API", "기록 · 일기 검색 ?q=", icon="springboot")
box(1035, 490, "Query Cache", "search_interpretation", icon="mysql")
box(1035, 640, "Gemini 3.8 Flash", "연관어 확장 · temp 0", icon="googlegemini")
box(1035, 790, "Gemini Embedding 2", "검색어 벡터", icon="googlegemini")

edge([(250 + R, y2), (620 + L - 4, y2)], "q = \"고기\"", (435, y2 - 12))
edge([(620 + R, y2), (770, y2), (770, 490), (1035 + L - 4, 490)], "lookup", (900, 478), anchor="end")
edge([(770, y2), (1035 + L - 4, y2)], "cache miss", (900, y2 - 12), anchor="end")
edge([(770, y2), (770, 790), (1035 + L - 4, 790)])

# ranking component
rx, ry, rw, rh = 1290, 455, 470, 370
parts.append(f'<rect x="{rx}" y="{ry}" width="{rw}" height="{rh}" rx="10" fill="#FFFFFF" stroke="{BORDER}" '
             f'stroke-width="1.4"/>')
logo("springboot", rx + 20, ry + 16, 30)
text(rx + 62, ry + 30, "Hybrid Ranking", 18, 700)
text(rx + 62, ry + 51, "VisitService · 관련도 순 정렬", 13.5, 500, SUB)
rows = [("Text match", "장소명 · 메모 · 동행"), ("AI tags", "색인된 숨은 태그"),
        ("Related terms", "Gemini 연관어"), ("Vector ≥ 0.65", "코사인 유사도")]
for i, (title, detail) in enumerate(rows):
    yy = ry + 110 + i * 62 + (14 if i >= 2 else 0)
    parts.append(f'<circle cx="{rx + 36}" cy="{yy - 5}" r="13" fill="{ACCENT if i < 2 else "#FFFFFF"}" '
                 f'stroke="{ACCENT}" stroke-width="1.6"/>')
    text(rx + 36, yy, str(i + 1), 14, 700, "#FFFFFF" if i < 2 else ACCENT, "middle")
    text(rx + 62, yy, title, 16, 700)
    text(rx + 230, yy, detail, 14, 500, SUB)
div = ry + 110 + 62 + 38
parts.append(f'<line x1="{rx + 20}" y1="{div}" x2="{rx + rw - 20}" y2="{div}" stroke="#E2E8F0" '
             f'stroke-dasharray="4 4"/>')
text(rx + rw - 20, div - 8, "ai=false · 즉시", 12.5, 700, ACCENT, "end")
text(rx + rw - 20, div + 18, "ai=true · 뒤에 추가", 12.5, 700, SUB, "end")

edge([(1035 + R, 490), (1240, 490), (1240, 560), (rx - 4, 560)])
edge([(1035 + R, 640), (rx - 4, 640)], "terms", (1222, 628))
edge([(1035 + R, 790), (rx - 4, 790)], "vector", (1222, 778))
# text match straight from the API
edge([(620, y2 + BH / 2), (620, 856), (rx + 120, 856), (rx + 120, ry + rh + 4)], "text · tag match", (900, 846))
# stored index from lane 1
edge([(1420, y1 + BH / 2), (1420, 300), (1640, 300), (1640, ry - 4)], "index", (1655, 410),
     color=SOFT, dash="6 5", anchor="start")
# response back to the client
edge([(rx + 80, ry), (rx + 80, 400), (250, 400), (250, y2 - BH / 2 - 4)], "ranked results", (760, 392))

svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">'
       '<defs>'
       '<marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" markerHeight="8" orient="auto">'
       f'<path d="M0,1 L9,5 L0,9 z" fill="{EDGE}"/></marker>'
       '<marker id="arrow-soft" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" markerHeight="8" orient="auto">'
       f'<path d="M0,1 L9,5 L0,9 z" fill="{SOFT}"/></marker>'
       '</defs><g transform="translate(-90,-30)">' + "".join(parts) + "</g></svg>")
OUT.write_text(svg, encoding="utf-8")
print("wrote", OUT)
