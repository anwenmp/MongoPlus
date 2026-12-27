"""Refresh the skill from the MongoPlus checkout. Never run this against an installed copy."""
from pathlib import Path
import subprocess
import sys

if __name__ == "__main__":
    for name in ("build_annotations.py", "complete_topics.py", "check_links.py"):
        subprocess.run([sys.executable, str(Path(__file__).with_name(name))], check=True)
