# 提取上游 macOS 面板的控件清单（ScrubSlider / PillSwitchRow / ToggleRow ...）
import re
import glob
import os

BASE = "D:/xm/deyva_src/upstream/modern_UI/Spektrafilm/Spektrafilm/Panels/Sections"
KINDS = r"(?:ScrubSlider|PillSwitchRow|ToggleRow|SwitchRow|MenuRow|SegmentedRow|PickerRow|ValueRow|ActionRow)"
CALL = re.compile(KINDS + r"\(")
LABEL = re.compile(r'label:\s*(?:L\()?"([^"]{1,40})"')
ZH = re.compile(r'zh:\s*"([^"]{1,30})"')
RANGE = re.compile(r"range:\s*([^\n,]{1,26})")

os.chdir(BASE)
total = 0
for f in sorted(glob.glob("*.swift")):
    s = open(f, encoding="utf-8", errors="ignore").read()
    found = []
    for m in CALL.finditer(s):
        head = s[m.start():m.start() + 420]
        lab = LABEL.search(head)
        if not lab:
            continue
        zh = ZH.search(head)
        rg = RANGE.search(head)
        found.append((m.group(0)[:-1], lab.group(1), zh.group(1) if zh else "", rg.group(1).strip() if rg else ""))
    if not found:
        continue
    print("\n=== %s (%d) ===" % (f, len(found)))
    seen = set()
    for kind, lab, zh, rg in found:
        if (lab, zh) in seen:
            continue
        seen.add((lab, zh))
        total += 1
        print("  [%-13s] %-28s %-14s %s" % (kind, lab, ("(" + zh + ")") if zh else "", rg))
print("\n合计控件（去重后）:", total)
