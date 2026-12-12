"""Check local relative Markdown links in versioned and new AI Tutor documents."""
from __future__ import annotations

from pathlib import Path
import re
import subprocess
from urllib.parse import unquote, urlsplit


ROOT = Path(__file__).resolve().parents[2]
LINK = re.compile(r"(?<!!)\[[^\]]+\]\(([^)]+)\)")


def main() -> None:
    tracked = subprocess.check_output(
        ["git", "ls-files", "--cached", "--others", "--exclude-standard", "--", "ai-tutor"],
        cwd=ROOT, text=True,
    ).splitlines()
    broken: list[str] = []
    for relative in tracked:
        if not relative.endswith(".md"):
            continue
        path = ROOT / relative
        if not path.is_file():
            continue
        for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            for match in LINK.finditer(line):
                target = match.group(1).strip().strip("<>")
                parsed = urlsplit(target)
                if parsed.scheme or parsed.netloc or not parsed.path:
                    continue
                resolved = (path.parent / unquote(parsed.path)).resolve()
                if not resolved.exists():
                    broken.append(f"{relative}:{line_number}: {target}")
    for item in broken:
        print(item)
    print(f"Broken relative links: {len(broken)}")
    raise SystemExit(bool(broken))


if __name__ == "__main__":
    main()
