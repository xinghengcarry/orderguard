#!/usr/bin/env python3
"""盯「单人世界能不能真正进服」的极简探针。

只回答一个问题：点进世界之后，客户端到底连上了没有。
0.2.3 之前这里必定是「登录超时」（登录载荷 needsResponse 卡死握手），
修好后应该是 `joined the game`。

用法：
    python tools/watch_login.py            # 等下一次会话，最多 10 分钟
    python tools/watch_login.py --minutes 20

判定依据（都在 logs/latest.log 里）：
    成功 → `logged in with entity id`（PlayerList；单人模式下 `joined the game` 是聊天栏文本，不进日志）
    失败 → `Took too long to log in` / `Failed to read ... lock` / 崩溃
注意：`lost connection: 连接中断` 在玩家主动退出时也会出现，不能当失败。
"""
import argparse
import os
import re
import sys
import time

LOG = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../../../logs/latest.log"))

PAT_JOIN = re.compile(r"logged in with entity id")
PAT_FAIL = re.compile(r"Took too long to log in|Failed to read .* lock|"
                      r"Exception in thread|Game crashed|Error loading mods")
PAT_OG = re.compile(r"\[序衡\]")
PAT_PAYLOAD = re.compile(r"orderguard:layout with index|Dispatching wrapped packet reply for channel orderguard")


def read_text(path):
    raw = open(path, "rb").read()
    try:
        return raw.decode("gbk")
    except UnicodeDecodeError:
        return raw.decode("utf-8", "replace")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--minutes", type=float, default=10)
    args = parser.parse_args()

    deadline = time.time() + args.minutes * 60
    offset = 0
    head = b""

    # 从当前文件末尾开始：只关心「现在开始」发生的事
    if os.path.exists(LOG):
        offset = os.path.getsize(LOG)
        head = open(LOG, "rb").read(64)

    print("[探针] 已就绪，等待下一次进服（最多 %.0f 分钟）" % args.minutes, flush=True)
    buf = ""
    while time.time() < deadline:
        try:
            size = os.path.getsize(LOG)
        except OSError:
            time.sleep(1.5)
            continue
        if size < offset:
            offset = 0
            buf = ""
            print("[探针] 日志被截断（新会话），从头读", flush=True)
        if size > offset:
            with open(LOG, "rb") as handle:
                handle.seek(offset)
                chunk = handle.read(size - offset)
                offset = size
            try:
                text = chunk.decode("gbk")
            except UnicodeDecodeError:
                text = chunk.decode("utf-8", "replace")
            buf += text
            lines = buf.splitlines()
            buf = lines.pop() if lines and not text.endswith("\n") else ""

            og = [l for l in lines if PAT_OG.search(l)]
            payload = [l for l in lines if PAT_PAYLOAD.search(l)]
            joins = [l for l in lines if PAT_JOIN.search(l)]
            fails = [l for l in lines if PAT_FAIL.search(l)]

            if payload:
                for line in payload:
                    print("[载荷] " + line.strip()[:180], flush=True)
            if og:
                for line in og:
                    print("[序衡] " + line.strip()[:180], flush=True)
            if joins:
                print("\n=== 结果：进服成功 ===", flush=True)
                for line in joins:
                    print("  " + line.strip()[:200], flush=True)
                return 0
            if fails:
                print("\n=== 结果：失败 ===", flush=True)
                for line in fails:
                    print("  " + line.strip()[:200], flush=True)
                return 1
        time.sleep(1.5)

    print("[探针] 超时，窗口内没有看到 joined the game", flush=True)
    return 2


if __name__ == "__main__":
    sys.exit(main())
