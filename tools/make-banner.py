#!/usr/bin/env python3
"""把 docs/screenshots/ 里的手机截图拼成 README 顶部 banner。

用法：
    python tools/make-banner.py

产出：docs/assets/banner.png（1600x520）与 docs/assets/banner-dark.png。
截图里的数据全部是演示数据（app/src/debug 的 DemoSeedReceiver 灌的）。

banner 布局：左侧 logo + 标题 + 一句话，右侧手机截图拼贴。
logo 从 LOGO 指定的文件读（1024x1024 方图），自动做圆角；文件不存在就跳过 logo，
文字左移补位 —— 这样图标定稿前后脚本都能跑。
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parent.parent
SHOTS = ROOT / "docs" / "screenshots"
OUT = ROOT / "docs" / "assets"

# 应用图标：tools/render_launcher_icon.py 从 launcher 矢量渲染的 PNG。
# 浅色 banner 用日版（icon-light）、深色 banner 用夜版（icon-dark）——
# 与系统深色模式下 launcher 自动切换的行为一致，也让两套图标都有露脸。
# 尺寸按「banner 高度的 1/4 左右」取；文件不存在则退回纯文字布局。
LOGO_LIGHT = Path(__file__).resolve().parent.parent / "docs" / "assets" / "icon-light.png"
LOGO_DARK = Path(__file__).resolve().parent.parent / "docs" / "assets" / "icon-dark.png"
LOGO_SIZE = 128           # banner 里的展示边长
LOGO_CORNER = 30          # 圆角半径；launcher 图标观感

# 中文字体：Pillow 默认字体不含中文，不指定会渲染成方块
FONT_BOLD = "C:/Windows/Fonts/msyhbd.ttc"
FONT_REG = "C:/Windows/Fonts/msyh.ttc"

# banner 里展示哪几张（顺序即从左到右）。空间不足时从最左开始丢，
# 最右的（card 校园卡）保底 —— 打字机式截断，保证关键页面留到最后。
PICK = ["today", "schedule", "electricity", "focus_stats", "card"]

# 模拟器状态栏高度：截图时保留它会让 banner 显得杂，裁掉
STATUS_BAR = 96

W, H = 1600, 520
PHONE_H = 430                      # 每张手机图的目标高度
CORNER = 26
GAP = 34
SIDE_PAD = 60


def rounded(img: Image.Image, radius: int) -> Image.Image:
    """给图片加圆角（RGBA）。"""
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, img.size[0] - 1, img.size[1] - 1], radius=radius, fill=255
    )
    out = img.convert("RGBA")
    out.putalpha(mask)
    return out


def shadowed(img: Image.Image, blur: int = 18, offset: int = 10) -> Image.Image:
    """加一层柔和投影，返回比原图大一圈的画布。"""
    pad = blur * 2 + offset
    canvas = Image.new("RGBA", (img.width + pad * 2, img.height + pad * 2), (0, 0, 0, 0))
    sh = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    alpha = img.split()[3]
    sh.paste((15, 23, 42, 105), (pad, pad + offset), alpha)
    sh = sh.filter(ImageFilter.GaussianBlur(blur))
    canvas.alpha_composite(sh)
    canvas.alpha_composite(img, (pad, pad))
    return canvas, pad


def load_logo(path: Path):
    """读应用图标并做圆角；文件不存在返回 None（banner 退回纯文字布局）。"""
    if not path.exists():
        return None
    im = Image.open(path).convert("RGBA")
    im = im.resize((LOGO_SIZE, LOGO_SIZE), Image.LANCZOS)
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, im.size[0] - 1, im.size[1] - 1], radius=LOGO_CORNER, fill=255
    )
    im.putalpha(mask)
    return im


def build(bg, fg_title, fg_sub, name: str, logo_path: Path) -> None:
    canvas = Image.new("RGBA", (W, H), bg)
    draw = ImageDraw.Draw(canvas)

    # 文字区：banner 左侧 logo + 标题，右侧放手机
    logo = load_logo(logo_path)
    if logo is not None:
        canvas.alpha_composite(logo, (SIDE_PAD, 130))
        text_x = SIDE_PAD + LOGO_SIZE + 32
    else:
        text_x = SIDE_PAD
    draw.text((text_x, 150), "ZZUPocket", fill=fg_title,
              font=ImageFont.truetype(FONT_BOLD, 64))
    draw.text((text_x, 240), "郑州大学校园助手", fill=fg_sub,
              font=ImageFont.truetype(FONT_REG, 36))
    draw.text((text_x, 300), "课表 · 考试 · 日历 · 电费 · 校园卡 · 小组件", fill=fg_sub,
              font=ImageFont.truetype(FONT_REG, 24))

    # 手机区：从右往左排，裁掉状态栏后等比缩放
    phones = []
    for key in PICK:
        im = Image.open(SHOTS / f"{key}.png").convert("RGB")
        im = im.crop((0, STATUS_BAR, im.width, im.height))
        scale = PHONE_H / im.height
        im = im.resize((int(im.width * scale), PHONE_H), Image.LANCZOS)
        phones.append(rounded(im, CORNER))

    # 保护线用**实测文字宽度**：最宽一行（标语）的实际像素 + 余量，
    # 手机区从这之后开始；塞不下就整张丢掉最左那张（手机少一张也比压住字强）。
    font_sub = ImageFont.truetype(FONT_REG, 24)
    text_right = text_x + int(max(
        draw.textlength("ZZUPocket", font=ImageFont.truetype(FONT_BOLD, 64)),
        draw.textlength("郑州大学校园助手", font=ImageFont.truetype(FONT_REG, 36)),
        draw.textlength("课表 · 考试 · 日历 · 电费 · 校园卡 · 小组件", font=font_sub),
    )) + 44

    while phones:
        total_w = sum(p.width for p in phones) + GAP * (len(phones) - 1)
        x = W - SIDE_PAD - total_w
        if x >= text_right:
            break
        dropped = phones.pop(0)
        print(f"  放弃一张手机图（{PICK[len(PICK) - len(phones) - 1]}）避免压住文字")

    y = (H - PHONE_H) // 2
    for p in phones:
        card, pad = shadowed(p)
        canvas.alpha_composite(card, (x - pad, y - pad))
        x += p.width + GAP

    OUT.mkdir(parents=True, exist_ok=True)
    canvas.convert("RGB").save(OUT / name, optimize=True)
    print("写出", OUT / name)


if __name__ == "__main__":
    build((248, 250, 252, 255), (15, 23, 42, 255), (71, 85, 105, 255),
          "banner.png", LOGO_LIGHT)
    build((13, 17, 23, 255), (241, 245, 249, 255), (148, 163, 184, 255),
          "banner-dark.png", LOGO_DARK)
