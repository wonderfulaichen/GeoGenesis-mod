#!/usr/bin/env python3
"""标准图 A 一键对拍（2026-12-26）。

在标准图上跑"改了水文之后有没有偏"：重出 1401x1401 正典图（生产 provider），
与 `handoff/attachments/baseline-schema238-A.png` 逐字节比 SHA256。
相同 ⇒ PASS（exit 0）；不同 ⇒ 打印分类计数差 / 差异转移 / 生成差异图（exit 1）。

用法：
  python tools/standard-view-check.py                 # 重出正典图再比对（约 5~8 分钟）
  python tools/standard-view-check.py --png x.png     # 只比对已有 PNG（不重出）

完整口径见 handoff/attachments/baseline-schema238-metadata-20261226.txt：
  `gradlew runCanonicalViewProbe -Dhydro.viaProvider=true`（默认中心 (-540,1137)，不带其他 -D）；
  配置 run/config/geogenesis-common.toml SHA e04136b9…；seed 9139912035078620160；r=700。
  baseline schema 238：sea 1822 / lake 184316 / river 47408 / dry 1729255。
"""
import hashlib
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MDK = ROOT / 'forge-1.20.1-47.4.10-mdk'
REF = ROOT / 'handoff' / 'attachments' / 'baseline-schema238-A.png'
EXPECT_SHA = '275f2b4f7fb965527d9c565bd830199ab59ca1ebd26631f6e8bfac8ded1a978c'
OUT_DIR = MDK / 'build' / 'standard-view'
SEA, LAKE, RIVER = 0x1F4E79, 0x4A90E2, 0x00E5D0
NAMES = {SEA: 'sea', LAKE: 'lake', RIVER: 'river'}


def sha256(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def render():
    """重出正典图（生产 provider，默认中心 = ViewSpec 当前标准中心），返回 PNG 路径。"""
    exe = 'gradlew.bat' if os.name == 'nt' else './gradlew'
    cmd = [exe, 'runCanonicalViewProbe', '-Dhydro.viaProvider=true', '--console=plain']
    print('>', ' '.join(cmd), '(cwd =', MDK, ')')
    r = subprocess.run(cmd, cwd=str(MDK))
    if r.returncode != 0:
        print('FAIL: runCanonicalViewProbe exit', r.returncode)
        sys.exit(2)
    dirs = sorted((MDK / 'build' / 'hydro-reassessment').glob('canonical-*'), key=lambda p: p.stat().st_mtime)
    for d in reversed(dirs):
        m = d / 'metrics.txt'
        if (d / 'canonical.png').exists() and m.exists() and 'centre=(-540,1137)' in m.read_text(encoding='utf-8'):
            OUT_DIR.mkdir(parents=True, exist_ok=True)
            dst = OUT_DIR / 'check-latest.png'
            dst.write_bytes((d / 'canonical.png').read_bytes())
            print('rendered ->', d)
            return dst
    print('FAIL: 最新 canonical-* 目录里没有中心 (-540,1137) 的图（默认中心被改了？）')
    sys.exit(2)


def compare(produced):
    got = sha256(produced)
    ref_sha = sha256(REF)
    if got == ref_sha:
        print('PASS 标准图 A 逐字节一致:', got)
        print('  口径：seed 9139912035078620160 / 中心 (-540,1137) / r=700 / -Dhydro.viaProvider=true')
        return 0
    if got == EXPECT_SHA:
        print('PASS（参考 PNG 文件与 EXPECT_SHA 不符但产物等于期望值，请核对 REF 文件）:', got)
        return 0
    print('DIFF 与标准图不一致')
    print('  produced:', got, produced)
    print('  expected:', EXPECT_SHA, '(ref file', ref_sha + ')')
    from PIL import Image
    a = Image.open(produced).convert('RGB')
    b = Image.open(REF).convert('RGB')
    if a.size != b.size:
        print('  size mismatch', a.size, b.size)
        return 1
    n = a.size[0]
    pa, pb = a.load(), b.load()

    def cls(rgb):
        v = rgb[0] << 16 | rgb[1] << 8 | rgb[2]
        return NAMES.get(v, 'dry')

    ca, cb, trans = {}, {}, {}
    diff = []
    for y in range(n):
        for x in range(n):
            ka, kb = cls(pa[x, y]), cls(pb[x, y])
            ca[ka] = ca.get(ka, 0) + 1
            cb[kb] = cb.get(kb, 0) + 1
            if ka != kb:
                k = ka + '->' + kb
                trans[k] = trans.get(k, 0) + 1
                diff.append((x, y, ka, kb))
    print('  counts produced:', ca)
    print('  counts standard:', cb)
    print('  diff pixels:', len(diff), trans)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = Image.new('RGB', (n, n), (30, 30, 30))
    po = out.load()
    for x in range(n):
        for y in range(n):
            r = pb[x, y]
            v = r[0] << 16 | r[1] << 8 | r[2]
            po[x, y] = (60, 60, 60) if v not in NAMES else tuple(c // 2 for c in r)
    for x, y, ka, kb in diff:
        po[x, y] = (255, 60, 60) if ka == 'dry' else (255, 220, 60)
    diff_png = OUT_DIR / 'check-diff.png'
    out.save(diff_png)
    print('  diff image ->', diff_png, '(红 = 新增水/变水, 黄 = 水变了类型/消失; 底图 = 标准图减半亮度)')
    return 1


def main():
    args = sys.argv[1:]
    if args and args[0] == '--png':
        if len(args) < 2:
            print('用法: standard-view-check.py [--png path]')
            return 2
        return compare(Path(args[1]))
    return compare(render())


if __name__ == '__main__':
    sys.exit(main())
