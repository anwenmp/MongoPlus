"""Run the installed skill-creator validator with its real Python dependencies."""
import argparse
import os
from pathlib import Path
import subprocess
import sys

skill = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument("--validator", required=True, type=Path)
args = parser.parse_args()
subprocess.run([sys.executable, str(args.validator), str(skill)], check=True,
               env={**os.environ, "PYTHONUTF8": "1"})
