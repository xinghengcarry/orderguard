#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""序衡 · 启动审计监听器

盯 logs/latest.log（游戏用 GBK 写）与 crash-reports/，把「异常 / 序号冲突 / 序衡告警」
抓出来汇总成报告。游戏重启会截断 latest.log，脚本能识别并当作新会话。

用法：
    python tools/watch_log.py                 # 默认守 20 分钟
    python tools/watch_log.py --minutes 45    # 自定义时长
    python tools/watch_log.py --once          # 只扫一遍现有日志（不进循环）

输出：
    log-audit/<时间戳>.txt   人读
    log-audit/<时间戳>.json  机读
"""

import argparse
import json
import os
import re
import sys
import time
from datetime import datetime

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", ".."))
GAME_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", ".."))
# tools/ 在 工作区/开发/序衡DLC-开发工程/tools，游戏根在 上四级
GAME_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", ".."))
LOG_PATH = os.path.join(GAME_DIR, "logs", "latest.log")
CRASH_DIR = os.path.join(GAME_DIR, "crash-reports")
OUT_DIR = os.path.join(os.path.dirname(__file__), "..", "log-audit")

# 明显不是问题、但在日志里带 "Error/Exception" 字样的噪声
IGNORE = [
    "IMBlocker",
    "not found, ignored",
    "Unable to play unknown soundEvent",
    "Could not find sound",
    "Missing sound",
    "Skipping bad",
    "No data fixer",
    "Ignoring unknown model",
    "Unknown recipe",
    "texture not found",           # 资源包缺图，跟本模组无关
    "Exception loading model",
    "java.lang.ClassNotFoundException: com.enxv",
    "OCULUS",
    "Oculus",
    "Sodium",
    "Embeddium",
    "shader",
    "Narrator",
    "Last packet",
    "Unknown packet",
]

FATAL = re.compile(
    r"(Exception in thread|Caused by:|Game crashed|Mixin apply failed|Injection error|"
    r"NoSuchMethodError|NoClassDefFoundError|ClassCastException|"
    r"ArrayIndexOutOfBoundsException|NegativeArraySizeException|"
    r"ConcurrentModificationException|StackOverflowError|OutOfMemoryError|"
    r"Failed to load|Unable to initialise|Exception ticking|Ticking entity|Ticking block)",
    re.I,
)
SOFT = re.compile(r"(\[序衡\]|\[DLC\].*(?:失败|异常|缺|冲突)|ERROR|WARN.*(?:ordinal|枚举|Profession))", re.I)
ORDINAL = re.compile(r"([A-Z][A-Z0-9_]{2,})\s*ordinal\s*=\s*(\d+)|ordinal\s*=\s*(\d+).*?([A-Z][A-Z0-9_]{2,})")
SOFTWARE = re.compile(r"(?:已注入职业|注册职业|已注入异常状态|Profession=)")
TIMESTAMP = re.compile(r"^\[([^\]]+)\]")


def decode(raw):
    for enc in ("gbk", "utf-8"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", "replace")


def ignored(line):
    return any(token in line for token in IGNORE)


class Auditor:
    def __init__(self):
        self.sessions = 0
        self.offset = 0
        self.fatals = []
        self.softs = []
        self.ordinals = {}          # name -> [ordinal,...]
        self.ordinal_table = None
        self.orderguard = []        # [序衡] 行
        self.dlc_lines = []
        self.crash_files = set()
        self.seen = set()
        self.started = datetime.now()

    # ---------------------------------------------------------------- 采集

    def feed(self, text, new_session=False):
        if new_session:
            self.sessions += 1
        for line in text.splitlines():
            line = line.rstrip()
            if not line or line in self.seen:
                continue
            if ignored(line):
                continue

            if FATAL.search(line):
                self.seen.add(line)
                self.fatals.append(line[:400])
                continue
            if "[序衡]" in line:
                self.orderguard.append(line[:400])
            if SOFTWARE.search(line) or "ordinal=" in line:
                self.dlc_lines.append(line[:400])
            for m in ORDINAL.finditer(line):
                name = m.group(1) or m.group(4)
                num = m.group(2) or m.group(3)
                if name and num:
                    self.ordinals.setdefault(name, [])
                    if int(num) not in self.ordinals[name]:
                        self.ordinals[name].append(int(num))
            if re.search(r"0=NONE, 1=SOLDIER", line):
                self.ordinal_table = line[:500]
            if SOFT.search(line) and "WARN" in line:
                self.seen.add(line)
                self.softs.append(line[:400])

    def scan_crashes(self):
        new = []
        if os.path.isdir(CRASH_DIR):
            for name in sorted(os.listdir(CRASH_DIR)):
                if not name.endswith(".txt"):
                    continue
                path = os.path.join(CRASH_DIR, name)
                if path in self.crash_files:
                    continue
                if os.path.getmtime(path) < self.started.timestamp() - 60:
                    self.crash_files.add(path)
                    continue
                self.crash_files.add(path)
                new.append(name)
        return new

    # ---------------------------------------------------------------- 判定

    def conflicts(self):
        """同名常量拿到过多个 ordinal（正常应只有一个；多次注入会被后者覆盖）。"""
        out = []
        for name, nums in self.ordinals.items():
            if len(nums) > 1:
                out.append("%s 出现过 %s" % (name, nums))
        return out

    def duplicate_ordinals(self):
        """不同常量抢同一个 ordinal —— 会导致 byId 指错人。"""
        owner = {}
        out = []
        for name, nums in self.ordinals.items():
            for num in nums:
                if num in owner and owner[num] != name:
                    out.append("ordinal %d 同时属于 %s 与 %s" % (num, owner[num], name))
                owner[num] = name
        return out

    def verdict(self):
        problems = []
        if self.fatals:
            problems.append("异常 %d 条" % len(self.fatals))
        if self.duplicate_ordinals():
            problems.append("序号冲突 %d 处" % len(self.duplicate_ordinals()))
        if not self.orderguard:
            problems.append("没有看到任何 [序衡] 日志（没装/没加载？）")
        return problems

    # ---------------------------------------------------------------- 输出

    def report(self):
        lines = []
        add = lines.append
        add("=" * 78)
        add("序衡 · 启动审计报告    %s" % datetime.now().strftime("%Y-%m-%d %H:%M:%S"))
        add("日志：%s" % LOG_PATH)
        add("会话数：%d（每次游戏重启 +1）" % self.sessions)
        add("=" * 78)

        add("")
        add("【1】致命异常（%d）" % len(self.fatals))
        for item in self.fatals[:40]:
            add("  ! " + item)
        if not self.fatals:
            add("  （无）")

        add("")
        add("【2】序衡日志（%d 行）" % len(self.orderguard))
        for item in self.orderguard:
            add("  " + item)
        if not self.orderguard:
            add("  （无 —— 本模组可能没加载）")

        add("")
        add("【3】职业/减益注入序号")
        for name in sorted(self.ordinals):
            add("  %-24s %s" % (name, self.ordinals[name]))
        if not self.ordinals:
            add("  （无）")

        add("")
        add("【4】最终职业序号表")
        add("  " + (self.ordinal_table or "（日志里没有 0=NONE, 1=SOLDIER 那一行）"))

        add("")
        dup = self.duplicate_ordinals()
        add("【5】序号冲突（%d）" % len(dup))
        for item in dup:
            add("  ! " + item)
        if not dup:
            add("  （无）")

        multi = self.conflicts()
        add("")
        add("【6】同一常量多次拿到不同序号（正常：DCR 合并会重试，最终应只落一个）")
        for item in multi:
            add("  · " + item)
        if not multi:
            add("  （无）")

        add("")
        add("【7】WARN 摘要（%d）" % len(self.softs))
        for item in self.softs[:30]:
            add("  · " + item)
        if not self.softs:
            add("  （无）")

        add("")
        add("【8】新崩溃报告")
        crashes = self.scan_crashes()
        for item in crashes:
            add("  ! " + item)
        if not crashes:
            add("  （无）")

        add("")
        problems = self.verdict()
        add("=" * 78)
        add("结论：" + ("未发现异常" if not problems else "；".join(problems)))
        add("=" * 78)
        return "\n".join(lines)

    def json_report(self):
        return {
            "generatedAt": datetime.now().isoformat(timespec="seconds"),
            "sessions": self.sessions,
            "fatal": self.fatals,
            "orderguard": self.orderguard,
            "ordinals": self.ordinals,
            "ordinalTable": self.ordinal_table,
            "duplicateOrdinals": self.duplicate_ordinals(),
            "multiOrdinalConstants": self.conflicts(),
            "warnings": self.softs,
            "verdict": self.verdict(),
        }


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--minutes", type=float, default=20.0)
    parser.add_argument("--once", action="store_true")
    args = parser.parse_args()

    os.makedirs(OUT_DIR, exist_ok=True)
    auditor = Auditor()
    deadline = time.time() + args.minutes * 60
    last_size = -1
    offset = 0
    head_signature = b""   # 文件前 64 字节：用来识别「游戏重启把日志换掉了」

    print("监听中：%s" % LOG_PATH)
    print("时长：%s 分钟%s" % (args.minutes, "（单次扫描）" if args.once else ""))

    while True:
        try:
            if os.path.exists(LOG_PATH):
                size = os.path.getsize(LOG_PATH)
                head = b""
                try:
                    with open(LOG_PATH, "rb") as handle:
                        head = handle.read(64)
                except Exception:
                    pass
                # 截断或换了新会话（首行变了）都要从头读，否则会跳过新日志的开头
                if size < offset or (head and head_signature and head != head_signature):
                    offset = 0
                    auditor.feed("\n", new_session=True)
                if head:
                    head_signature = head
                if size != offset or size != last_size:
                    with open(LOG_PATH, "rb") as handle:
                        handle.seek(offset)
                        chunk = handle.read()
                        offset = handle.tell()
                    if chunk:
                        auditor.feed(decode(chunk), new_session=(last_size < 0))
                last_size = size
        except Exception as failure:       # 文件被占用/换手
            print("读取失败（继续）：%s" % failure)

        if args.once or time.time() >= deadline:
            break
        time.sleep(0.8)

    stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
    text_path = os.path.join(OUT_DIR, stamp + ".txt")
    json_path = os.path.join(OUT_DIR, stamp + ".json")
    report = auditor.report()
    with open(text_path, "w", encoding="utf-8", newline="\n") as handle:
        handle.write(report + "\n")
    with open(json_path, "w", encoding="utf-8", newline="\n") as handle:
        json.dump(auditor.json_report(), handle, ensure_ascii=False, indent=2)

    print(report)
    print("\n报告已写入：\n  %s\n  %s" % (text_path, json_path))
    return 0 if not auditor.verdict() else 1


if __name__ == "__main__":
    sys.exit(main())
