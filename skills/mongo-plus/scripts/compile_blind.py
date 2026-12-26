"""Compile independent Java answers on the two isolated Spring Boot classpaths."""
import argparse
import json
from pathlib import Path
import subprocess
import tempfile

V = Path(__file__).resolve().parents[1] / 'validation'


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--jdk', type=Path, required=True)
    parser.add_argument('--source', type=Path, action='append', help='Java answer to check, repeat for more files')
    args = parser.parse_args()
    sources = args.source or sorted((V / 'blind').glob('*.java'))
    if not sources:
        parser.error('Provide --source or put an answer in validation/blind/')
    build = Path((V / 'latest-build.txt').read_text(encoding='utf8').strip())
    out = Path(tempfile.mkdtemp(prefix='blind-', dir=V))
    results = []
    for label in ('boot3', 'boot4'):
        cp = (build / f'{label}-classpath.txt').read_text(encoding='utf8').strip()
        for index, source in enumerate(sources):
            target = out / label / str(index)
            target.mkdir(parents=True)
            command = [str(args.jdk / 'bin/javac'), '-encoding', 'UTF-8', '-proc:none', '--release', '17',
                       '-cp', cp, '-d', str(target), str(source)]
            run = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
            (target / 'compile.log').write_bytes(run.stdout)
            if run.returncode:
                print(run.stdout.decode(errors='replace'))
            results.append({'profile': label, 'file': source.name, 'exit': run.returncode})
    (out / 'results.json').write_text(json.dumps(results, indent=2), encoding='utf8')
    print(json.dumps(results))
    return int(any(entry['exit'] for entry in results))


if __name__ == '__main__':
    raise SystemExit(main())
