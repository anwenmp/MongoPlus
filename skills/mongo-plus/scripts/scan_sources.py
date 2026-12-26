"""Build a fresh declaration inventory, excluding local test projects and generated files."""
import os
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

S = Path(__file__).resolve().parents[1]
R = S.parents[1]


def modules():
    pom = ET.parse(R / "pom.xml")
    names = [m.text for m in pom.findall("{*}modules/{*}module")]
    if (R / "mongo-plus-indexer/pom.xml").exists():
        names.append("mongo-plus-indexer")
    return sorted(set(names))


def scan():
    out = S / "audit/source-inventory.json"
    out.parent.mkdir(exist_ok=True)
    java = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
    subprocess.run([java, "-Dfile.encoding=UTF-8", str(S / "scripts/SourceInventory.java"),
                    str(R), str(out), *modules()], check=True)


if __name__ == "__main__":
    scan()
