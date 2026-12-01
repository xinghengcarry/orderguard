#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""存档体检：判断「世界不见了」到底是存档坏了，还是被锁/被跳过。

用法：
    python tools/check_save.py                # 体检 saves/ 下所有世界
    python tools/check_save.py 永生·零         # 只体检某一个

检查项：
  1. level.dat / level.dat_old 的 gzip + NBT 是否完整（能不能解析到文件末尾）；
  2. LevelName / DataVersion 是否存在；
  3. region / playerdata 数量；
  4. session.lock 状态，以及当前有没有 java 进程（决定它是不是「假锁」）。
"""

import gzip
import os
import struct
import subprocess
import sys

GAME_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", ".."))
SAVES = os.path.join(GAME_DIR, "saves")


def skip(d, i, tag):
    if tag == 1:
        return i + 1
    if tag == 2:
        return i + 2
    if tag == 3:
        return i + 4
    if tag == 4:
        return i + 8
    if tag == 5:
        return i + 4
    if tag == 6:
        return i + 8
    if tag == 7:
        n = struct.unpack(">i", d[i:i + 4])[0]
        return i + 4 + n
    if tag == 8:
        n = struct.unpack(">H", d[i:i + 2])[0]
        return i + 2 + n
    if tag == 9:
        et = d[i]
        n = struct.unpack(">i", d[i + 1:i + 5])[0]
        i += 5
        for _ in range(n):
            i = skip(d, i, et)
        return i
    if tag == 10:
        while True:
            t = d[i]
            if t == 0:
                return i + 1
            i = parse(d, i)
    if tag == 11:
        n = struct.unpack(">i", d[i:i + 4])[0]
        return i + 4 + 4 * n
    if tag == 12:
        n = struct.unpack(">i", d[i:i + 4])[0]
        return i + 4 + 8 * n
    raise ValueError("未知 NBT 标签 %d @%d" % (tag, i))


def parse(d, i=0):
    tag = d[i]
    i += 1
    nlen = struct.unpack(">H", d[i:i + 2])[0]
    name = d[i + 2:i + 2 + nlen].decode("utf-8", "replace")
    i += 2 + nlen
    start = i
    end = skip(d, i, tag)
    return end


def read_string_value(d, key):
    """在解压后的 NBT 里粗暴定位 key 后面的 TAG_String 值（足够做展示）。"""
    raw = d.find(key.encode("utf-8"))
    if raw < 0:
        return None
    i = raw + len(key)
    # key 后面通常紧跟 tag 字节 + 长度 + 内容；这里只做“能看出非空”的判断
    for probe in range(i, min(i + 8, len(d) - 2)):
        n = struct.unpack(">H", d[probe:probe + 2])[0]
        if 0 < n < 200 and probe + 2 + n <= len(d):
            chunk = d[probe + 2:probe + 2 + n]
            try:
                text = chunk.decode("utf-8")
            except UnicodeDecodeError:
                continue
            if text.strip():
                return text
    return None


def check_nbt(path):
    with open(path, "rb") as handle:
        raw = handle.read()
    data = gzip.decompress(raw)
    end = parse(data)
    return len(raw), len(data), end == len(data), data


def java_running():
    try:
        # tasklist 输出是 GBK，不能按 UTF-8 解
        raw = subprocess.run(["tasklist"], capture_output=True, timeout=10).stdout
        out = raw.decode("gbk", "replace")
        return sum(1 for line in out.splitlines() if line.lower().startswith("java"))
    except Exception:
        return -1


def main():
    target = sys.argv[1] if len(sys.argv) > 1 else None
    running = java_running()
    print("游戏目录：%s" % GAME_DIR)
    print("java 进程：%s" % ("无" if running == 0 else ("%d 个（游戏可能还在跑）" % running if running > 0 else "未知")))
    print()

    if not os.path.isdir(SAVES):
        print("找不到 saves 目录")
        return 1

    worlds = [d for d in sorted(os.listdir(SAVES))
              if not d.startswith(".") and os.path.isdir(os.path.join(SAVES, d))]
    if target:
        worlds = [d for d in worlds if d == target]
    if not worlds:
        print("saves/ 下没有世界目录（注意：目录名以 . 开头的会被原版忽略）")
        return 1

    bad = 0
    for name in worlds:
        root = os.path.join(SAVES, name)
        print("=" * 70)
        print("世界：%s" % name)
        level = os.path.join(root, "level.dat")
        old = os.path.join(root, "level.dat_old")

        if not os.path.exists(level):
            print("  !! 缺 level.dat —— 原版会直接跳过这个世界")
            bad += 1
            continue
        for label, path in (("level.dat", level), ("level.dat_old", old)):
            if not os.path.exists(path):
                print("  -- %s 不存在（可接受）" % label)
                continue
            try:
                packed, unpacked, complete, data = check_nbt(path)
                mark = "OK" if complete else "被截断"
                print("  %-13s %8d 字节 → 解压 %8d，NBT %s" % (label, packed, unpacked, mark))
                if not complete:
                    bad += 1
                if label == "level.dat":
                    title = read_string_value(data, "LevelName")
                    print("  %-13s %s" % ("LevelName", title or "（读不出）"))
            except Exception as failure:
                print("  !! %s 无法解析：%s" % (label, failure))
                bad += 1

        region = os.path.join(root, "region")
        regions = len([f for f in os.listdir(region) if f.endswith(".mca")]) if os.path.isdir(region) else 0
        players = os.path.join(root, "playerdata")
        players_n = len([f for f in os.listdir(players) if f.endswith(".dat")]) if os.path.isdir(players) else 0
        size = 0
        for base, _, files in os.walk(root):
            for f in files:
                try:
                    size += os.path.getsize(os.path.join(base, f))
                except OSError:
                    pass
        print("  region=%d 个   playerdata=%d 个   总大小=%.0f MB" % (regions, players_n, size / 1048576.0))

        lock = os.path.join(root, "session.lock")
        if os.path.exists(lock):
            st = os.stat(lock)
            print("  session.lock 存在（%d 字节）" % st.st_size)
            if running == 0:
                print("     → 当前没有 java 进程，这是**残留锁文件**：不影响列表显示，进世界时会被原版重写")
        else:
            print("  session.lock 不存在 → 下次进世界时会自动创建")

    print("=" * 70)
    if bad == 0:
        print("结论：所有世界的 level.dat 都完整。若列表里看不到，是「退出世界后锁还没释放 + 列表不自动刷新」，不是存档损坏。")
        print("      做法：退回标题后等 20~30 秒，或按 Esc 退出单人界面再进一次。")
    else:
        print("结论：有 %d 处文件问题，见上面的 !! 行。" % bad)
    return 0 if bad == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
