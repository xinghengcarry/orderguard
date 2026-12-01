#!/usr/bin/env bash
# Windows 可直接运行 python tools/run_checks.py；所有失败码原样返回。
set -eu
cd "$(dirname "$0")/.."
exec python tools/run_checks.py "$@"
