"""Build the NAS deployment ZIP from the Docker build inputs and deployment instructions."""
import argparse
import os
from pathlib import Path
from tempfile import NamedTemporaryFile
from zipfile import ZIP_DEFLATED, ZipFile


ROOT = Path(__file__).resolve().parents[1]
FILES = (
    "README.md", "CHANGELOG.md", "android/README.md",
    "docs/install.md", "docs/build.md", "docs/player.md", "docs/faq.md",
    ".env.example", ".dockerignore", "docker-compose.yml", "Dockerfile",
    "docker-entrypoint.sh", "backend/requirements.txt", "frontend/index.html",
    "frontend/package.json", "frontend/package-lock.json", "frontend/vite.config.js",
)
TREES = {
    "backend/app": {".py", ".sql"},
    "frontend/src": {".vue", ".js", ".css", ".png", ".jpg", ".svg", ".webp", ".woff2"},
}


def package(output: Path):
    sources = [ROOT / name for name in FILES]
    for directory, extensions in TREES.items():
        sources.extend(p for p in (ROOT / directory).rglob("*")
                       if p.is_file() and p.suffix.lower() in extensions
                       and not any(part.startswith(".") for part in p.relative_to(ROOT).parts))
    output.parent.mkdir(parents=True, exist_ok=True)
    with NamedTemporaryFile(dir=output.parent, delete=False) as tmp:
        temporary = Path(tmp.name)
    try:
        with ZipFile(temporary, "w", compression=ZIP_DEFLATED) as archive:
            for path in sorted(sources):
                if path.resolve() != path:
                    raise ValueError(f"Unexpected linked source: {path}")
                archive.write(path, path.relative_to(ROOT).as_posix())
        os.replace(temporary, output)
    finally:
        temporary.unlink(missing_ok=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="Destination .zip file")
    args = parser.parse_args()
    if args.output.suffix.lower() != ".zip":
        parser.error("output must be a .zip file")
    package(args.output)
