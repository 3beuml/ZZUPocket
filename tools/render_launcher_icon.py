#!/usr/bin/env python3
"""把 launcher 图标的矢量前景（res/drawable*/ic_launcher_foreground.xml）渲染成 PNG。

为什么需要这个脚本：launcher 图标是 XML 矢量，README/banner 引用不了；
真机截图要走设备、Android Studio 导出要开 IDE。这里把 <path> 里的几何
（全是圆角矩形）用 Pillow 逐条重绘，离线、可复现，改图标后重跑即可。

用法：
    python tools/render_launcher_icon.py

产出：
    docs/assets/icon-light.png   日版前景（浅色模式）
    docs/assets/icon-dark.png    夜版前景（深色模式）

保真度说明：
  - 前景三个 path 都是圆角矩形（h/v/a 圆弧语法的 M..h..a..z），按圆角矩形重绘；
  - 背景不是矢量的一部分——真实图标背景来自 adaptive-icon 的 <background>；
    这里用 iconBackground 颜色常量近似，若日后背景改成渐变/图，需同步改这里。
"""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
OUT = ROOT / "docs" / "assets"

# 矢量画布 108x108，前景按自适应图标规范落在中央 72x108 安全区。
# 渲染成方图时按 launcher 的真实裁切：背景铺满，前景居中。
VIEWPORT = 108
SIZE = 512

# 自适应图标背景色（res/values/ic_launcher_background.xml 或 manifest 里的颜色；
# 这里取与浅色/深色模式协调的底色 —— 与 launcher 预览一致的蓝灰底）
BG_LIGHT = (16, 42, 84, 255)      # 深蓝底，日版
BG_DARK = (10, 25, 47, 255)       # 更深的蓝底，夜版

# 前景来源：drawable（日版）与 drawable-night（夜版）
SOURCES = [
    (RES / "drawable" / "ic_launcher_foreground.xml", "icon-light.png", BG_LIGHT),
    (RES / "drawable-night" / "ic_launcher_foreground.xml", "icon-dark.png", BG_DARK),
]


def rounded_rect_from_path(path_data: str):
    """从 M..h..a..z 的圆角矩形 pathData 提取 (x, y, w, h, radius)。

    本图标 path 的固定形态（以绿块为例，注释说 (46,46) 32x32 r9）：

        M55,46 h14 a9,9..9,9 v14 a9,9..-9,9 h-14 a9,9..-9,-9 v-14 a9,9..9,-9 z

    M 的坐标是**圆弧段起点**（不是矩形左上角）：
      - 矩形左边 = M.x - r；上边 = M.y - r
      - 宽 = h 参数 + 2r（直线段 14 + 两端圆弧各前进 9）
      - 高 = v 参数 + 2r
    交叠方块是纯 M..h..v..h..v..z 矩形（无圆弧），同样按「r 取 0、
    宽高直接用 h/v 参数」处理 —— 统一逻辑：先试着取圆弧半径，取不到按 0。
    """
    m = re.match(r"M(-?\d+\.?\d*),(-?\d+\.?\d*)", path_data)
    if not m:
        return None
    mx, my = float(m.group(1)), float(m.group(2))
    r_m = re.search(r"a(\d+\.?\d*),\1", path_data)
    r = float(r_m.group(1)) if r_m else 0.0
    h_m = re.search(r"h(-?\d+\.?\d*)", path_data)
    v_m = re.findall(r"v(-?\d+\.?\d*)", path_data)
    if not h_m or not v_m:
        return None
    h_run = abs(float(h_m.group(1)))
    v_run = max(abs(float(v)) for v in v_m)
    # 有圆弧 = 直线段 + 两端各 r；无圆弧 = 参数本身就是全宽/全高
    w = h_run + 2 * r if r_m else h_run
    h = v_run + 2 * r if r_m else v_run
    if w <= 0 or h <= 0:
        return None
    return mx - r, my - r, w, h, r


def render(xml_path: Path, out_name: str, bg) -> Path:
    tree = ET.parse(xml_path)
    root = tree.getroot()
    scale = SIZE / VIEWPORT

    img = Image.new("RGBA", (SIZE, SIZE), bg)
    draw = ImageDraw.Draw(img)

    # <path> 是无前缀的子元素（默认命名空间），但属性带 android: 前缀
    for path in root.findall("path"):
        color = path.get("{http://schemas.android.com/apk/res/android}fillColor")
        data = path.get("{http://schemas.android.com/apk/res/android}pathData")
        if not color or not data:
            continue
        rect = rounded_rect_from_path(data)
        if rect is None:
            continue
        x, y, w, h, r = rect
        draw.rounded_rectangle(
            [x * scale, y * scale, (x + w) * scale, (y + h) * scale],
            radius=r * scale,
            fill=color,
        )

    out = OUT / out_name
    OUT.mkdir(parents=True, exist_ok=True)
    img.save(out, optimize=True)
    print("写出", out)
    return out


if __name__ == "__main__":
    for src, name, bg in SOURCES:
        if src.exists():
            render(src, name, bg)
        else:
            print("跳过（不存在）:", src)
