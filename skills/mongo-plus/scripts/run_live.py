"""Execute the published examples against a disposable local mongod, never an application URI."""
import argparse
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import tempfile
import time

S = Path(__file__).resolve().parents[1]
EXAMPLES = {"OrderFilters", "OrderWrites", "RemoveQualifiedItems", "Product", "OrderTotals", "QuoteJoin", "Invoice"}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--jdk", required=True, type=Path)
    parser.add_argument("--mongod", required=True, type=Path, help="Path to a local mongod executable")
    args = parser.parse_args()
    validation = S / "validation"
    build = Path((validation / "latest-build.txt").read_text(encoding="utf8"))
    cp = (build / "runtime-classpath.txt").read_text(encoding="utf8")
    out = Path(tempfile.mkdtemp(prefix="live-", dir=validation))
    sources = {}
    for path in (S / "references").glob("*.md"):
        for block in re.findall(r"```java\s*\n(.*?)```", path.read_text(encoding="utf8"), re.S):
            match = re.search(r"public class (\w+)", block)
            if match and match[1] in EXAMPLES:
                source = out / (match[1] + ".java")
                source.write_text(block, encoding="utf8")
                sources[match[1]] = source
    if EXAMPLES != sources.keys():
        raise ValueError("Missing published examples: " + str(EXAMPLES - sources.keys()))
    subprocess.run([str(args.jdk / "bin/javac"), "-encoding", "UTF-8", "--release", "8", "-proc:none",
                    "-cp", cp, "-d", str(out), *sources.values(), S / "scripts/LiveValidation.java"], check=True)
    with tempfile.TemporaryDirectory(prefix="mongoplus-skill-") as db:
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            port = sock.getsockname()[1]
        with (out / "mongod.log").open("wb") as log:
            server = subprocess.Popen([str(args.mongod), "--dbpath", db, "--bind_ip", "127.0.0.1",
                                       "--port", str(port), "--wiredTigerCacheSizeGB", "0.25"],
                                      stdout=log, stderr=subprocess.STDOUT,
                                      creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
            try:
                for _ in range(150):
                    if server.poll() is not None:
                        raise RuntimeError("Local server failed to start. See " + str(out / "mongod.log"))
                    with socket.socket() as sock:
                        if sock.connect_ex(("127.0.0.1", port)) == 0:
                            break
                    time.sleep(.1)
                else:
                    raise TimeoutError("Local mongod startup timed out")
                print("Live evidence:", out, flush=True)
                subprocess.run([str(args.jdk / "bin/java"), "-cp", str(out) + os.pathsep + cp,
                                "LiveValidation", str(port), str(out / "commands.jsonl")], check=True, timeout=90)
            finally:
                if server.poll() is None:
                    server.terminate()
                    server.wait(timeout=20)
    cases = [json.loads(line)["case"] for line in (out / "commands.jsonl").read_text(encoding="utf8").splitlines()]
    (out / "results.json").write_text(json.dumps({"cases": cases, "status": "PASS"}), encoding="utf8")
    (validation / "latest-live.txt").write_text(str(out), encoding="utf8")
    print("Compared", len(cases), "cases")


if __name__ == "__main__":
    main()
