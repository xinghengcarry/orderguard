"""Run the combined Forge LOGIN, PLAY, binding and dictionary checks from one compilation."""
from pathlib import Path
import subprocess
import sys

project = Path(__file__).resolve().parents[2]
command = [sys.executable, '-X', 'utf8', str(project / 'tools/run_login_session_checks.py'), '--combined-hud']
if '--output-dir' not in sys.argv:
    command.extend(['--output-dir', str(project / 'build/audit-checks/hud052-network')])
raise SystemExit(subprocess.call([*command, *sys.argv[1:]], cwd=project))
