#!/usr/bin/env python3
"""生成易宸商城演示商品图（本地 SVG，离线可用、风格统一）。

每张图 = 品类主题渐变背景 + 白色线框图标 + 品牌角标，输出到 app-ui/public/goods/。
"""
import os

OUT = os.path.join(os.path.dirname(__file__), "..", "yichen-mall-app-ui", "public", "goods")
os.makedirs(OUT, exist_ok=True)

ICONS = {
    "phone": '<rect x="300" y="170" width="200" height="360" rx="30" fill="none" stroke="#fff" stroke-width="12"/><line x1="365" y1="210" x2="435" y2="210" stroke="#fff" stroke-width="12" stroke-linecap="round"/><circle cx="400" cy="485" r="10" fill="#fff"/>',
    "phone2": '<rect x="300" y="170" width="200" height="360" rx="30" fill="none" stroke="#fff" stroke-width="12"/><line x1="365" y1="210" x2="435" y2="210" stroke="#fff" stroke-width="12" stroke-linecap="round"/><rect x="325" y="250" width="150" height="200" rx="8" fill="#fff" opacity=".2"/>',
    "tablet": '<rect x="240" y="180" width="320" height="340" rx="26" fill="none" stroke="#fff" stroke-width="12"/><circle cx="400" cy="480" r="9" fill="#fff"/>',
    "buds": '<circle cx="330" cy="380" r="52" fill="none" stroke="#fff" stroke-width="12"/><circle cx="470" cy="380" r="52" fill="none" stroke="#fff" stroke-width="12"/><path d="M330 328 Q400 250 470 328" fill="none" stroke="#fff" stroke-width="12" stroke-linecap="round"/><circle cx="330" cy="380" r="16" fill="#fff"/><circle cx="470" cy="380" r="16" fill="#fff"/>',
    "laptop": '<path d="M280 200 H520 V420 H280 Z" fill="none" stroke="#fff" stroke-width="12" stroke-linejoin="round"/><path d="M250 420 H550 L575 470 H225 Z" fill="none" stroke="#fff" stroke-width="12" stroke-linejoin="round"/>',
    "keyboard": '<rect x="230" y="300" width="340" height="180" rx="18" fill="none" stroke="#fff" stroke-width="12"/><g fill="#fff" opacity=".55"><rect x="258" y="330" width="40" height="30" rx="6"/><rect x="312" y="330" width="40" height="30" rx="6"/><rect x="366" y="330" width="40" height="30" rx="6"/><rect x="420" y="330" width="40" height="30" rx="6"/><rect x="474" y="330" width="40" height="30" rx="6"/><rect x="258" y="378" width="40" height="30" rx="6"/><rect x="312" y="378" width="40" height="30" rx="6"/><rect x="366" y="378" width="40" height="30" rx="6"/><rect x="420" y="378" width="40" height="30" rx="6"/><rect x="474" y="378" width="40" height="30" rx="6"/><rect x="300" y="426" width="200" height="30" rx="6"/></g>',
    "tshirt": '<path d="M320 210 L280 250 L320 300 L320 470 H480 V300 L520 250 L480 210 L440 235 Q400 275 360 235 Z" fill="none" stroke="#fff" stroke-width="12" stroke-linejoin="round"/>',
    "shoes": '<path d="M250 400 Q250 340 310 330 L380 320 Q420 315 450 340 L540 400 Q565 415 555 440 H250 Z" fill="none" stroke="#fff" stroke-width="12" stroke-linejoin="round"/><path d="M250 440 H555" stroke="#fff" stroke-width="12" stroke-linecap="round"/><path d="M350 335 L345 395 M395 328 L390 395" stroke="#fff" stroke-width="8" stroke-linecap="round" opacity=".6"/>',
    "candle": '<rect x="320" y="300" width="160" height="220" rx="16" fill="none" stroke="#fff" stroke-width="12"/><path d="M400 300 V260" stroke="#fff" stroke-width="10"/><path d="M400 258 Q382 236 400 208 Q418 236 400 258 Z" fill="#fff" opacity=".85"/><line x1="345" y1="350" x2="455" y2="350" stroke="#fff" stroke-width="8" opacity=".45"/>',
    "mug": '<rect x="290" y="280" width="180" height="230" rx="20" fill="none" stroke="#fff" stroke-width="12"/><path d="M470 330 Q535 330 535 395 Q535 460 470 460" fill="none" stroke="#fff" stroke-width="12"/><line x1="290" y1="340" x2="470" y2="340" stroke="#fff" stroke-width="8" opacity=".45"/>',
    "coffee": '<ellipse cx="400" cy="380" rx="90" ry="115" fill="none" stroke="#fff" stroke-width="12"/><path d="M400 265 Q455 380 400 495" fill="none" stroke="#fff" stroke-width="10" opacity=".8"/><path d="M350 290 Q320 380 350 470" fill="none" stroke="#fff" stroke-width="6" opacity=".4"/>',
    "dates": '<ellipse cx="360" cy="370" rx="52" ry="80" fill="none" stroke="#fff" stroke-width="12" transform="rotate(-18 360 370)"/><ellipse cx="455" cy="410" rx="52" ry="80" fill="none" stroke="#fff" stroke-width="12" transform="rotate(14 455 410)" opacity=".75"/>',
}

# slug -> (主题渐变起, 渐变止, 图标)
GOODS = {
    "phone-x5":    ("#6366f1", "#4338ca", "phone"),
    "phone-a3":    ("#818cf8", "#4f46e5", "phone2"),
    "pad-air":     ("#38bdf8", "#2563eb", "tablet"),
    "buds":        ("#a78bfa", "#6d28d9", "buds"),
    "laptop14":    ("#64748b", "#334155", "laptop"),
    "keyboard":    ("#6366f1", "#1e1b4b", "keyboard"),
    "tshirt":      ("#fb923c", "#ea580c", "tshirt"),
    "shoes":       ("#34d399", "#059669", "shoes"),
    "candle":      ("#fb7185", "#be123c", "candle"),
    "mug":         ("#60a5fa", "#1d4ed8", "mug"),
    "coffee":      ("#a16207", "#78350f", "coffee"),
    "dates":       ("#dc2626", "#7f1d1d", "dates"),
}

TPL = """<svg xmlns="http://www.w3.org/2000/svg" width="600" height="600" viewBox="0 0 600 600">
  <defs>
    <linearGradient id="g" x1="0" y1="0" x2="1" y2="1">
      <stop offset="0" stop-color="{c1}"/>
      <stop offset="1" stop-color="{c2}"/>
    </linearGradient>
    <radialGradient id="glow" cx="0.75" cy="0.2" r="0.8">
      <stop offset="0" stop-color="#fff" stop-opacity="0.22"/>
      <stop offset="1" stop-color="#fff" stop-opacity="0"/>
    </radialGradient>
  </defs>
  <rect width="600" height="600" fill="url(#g)"/>
  <rect width="600" height="600" fill="url(#glow)"/>
  <circle cx="120" cy="500" r="150" fill="#fff" opacity="0.05"/>
  <circle cx="520" cy="420" r="90" fill="#fff" opacity="0.04"/>
  {icon}
  <text x="48" y="556" font-family="Helvetica,Arial,sans-serif" font-size="22" font-weight="700"
        fill="#fff" opacity="0.75" letter-spacing="3">YICHEN</text>
</svg>
"""

for slug, (c1, c2, icon) in GOODS.items():
    svg = TPL.format(c1=c1, c2=c2, icon=ICONS[icon])
    with open(os.path.join(OUT, f"{slug}.svg"), "w", encoding="utf-8") as f:
        f.write(svg)

print(f"生成 {len(GOODS)} 张商品图 → {OUT}")
