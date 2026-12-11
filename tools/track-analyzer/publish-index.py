"""Publish beta-radio.bin and mega-catalog.json as a GitHub release.

The app reads https://github.com/OWNER/REPO/releases/download/TAG/index.json
and downloads both assets from the same release. The release must be public.
"""
import argparse
import hashlib
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def find_gh():
    for name in ("gh", "gh.exe"):
        found = shutil.which(name)
        if found:
            return found
    for candidate in (
        pathlib.Path(r"C:\Program Files\GitHub CLI\gh.exe"),
        pathlib.Path.home() / "AppData" / "Local" / "GitHubCLI" / "gh.exe",
    ):
        if candidate.is_file():
            return str(candidate)
    return ""


def run(command, dry_run=False):
    text = " ".join(str(part) for part in command)
    print(text, flush=True)
    if dry_run:
        return 0
    return subprocess.run(command, text=True, encoding="utf-8", errors="replace").returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", default=os.environ.get("GH_REPO", ""), help="owner/repository")
    parser.add_argument("--tag", required=True, help="release tag, for example index-1")
    parser.add_argument("--version", required=True, type=int, help="monotonic index version")
    parser.add_argument("--bin", required=True, type=pathlib.Path, help="beta-radio.bin")
    parser.add_argument("--catalog", required=True, type=pathlib.Path, help="mega-catalog.json")
    parser.add_argument("--title", default="", help="release title")
    parser.add_argument("--notes", default="", help="release notes")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    if not args.repo or "/" not in args.repo:
        parser.error("передайте --repo OWNER/REPO или задайте GH_REPO")
    if not args.bin.is_file():
        parser.error(f"нет файла {args.bin}")
    if not args.catalog.is_file():
        parser.error(f"нет файла {args.catalog}")
    if args.version <= 0:
        parser.error("--version должен быть больше нуля")

    gh = find_gh()
    if not gh:
        parser.error("GitHub CLI не найден. Установите gh и выполните gh auth login")
    if not args.dry_run:
        auth = subprocess.run([gh, "auth", "status"], capture_output=True, text=True)
        if auth.returncode != 0:
            print(auth.stdout, file=sys.stderr)
            print(auth.stderr, file=sys.stderr)
            parser.error("GitHub CLI не авторизован. Выполните: gh auth login")

    with tempfile.TemporaryDirectory(prefix="rr-index-") as temporary:
        work = pathlib.Path(temporary)
        binary = work / "beta-radio.bin"
        catalog = work / "mega-catalog.json"
        shutil.copy2(args.bin, binary)
        shutil.copy2(args.catalog, catalog)
        manifest = {
            "version": args.version,
            "bin": {
                "file": binary.name,
                "size": binary.stat().st_size,
                "sha256": sha256(binary),
            },
            "catalog": {
                "file": catalog.name,
                "size": catalog.stat().st_size,
                "sha256": sha256(catalog),
            },
        }
        manifest_path = work / "index.json"
        manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
                                 encoding="utf-8")
        print(f"version {args.version}")
        print(f"{binary.name}: {manifest['bin']['size']} bytes, {manifest['bin']['sha256']}")
        print(f"{catalog.name}: {manifest['catalog']['size']} bytes, {manifest['catalog']['sha256']}")

        title = args.title or f"Recommendation index {args.version}"
        exists = (not args.dry_run and subprocess.run(
            [gh, "release", "view", args.tag, "--repo", args.repo],
            capture_output=True, text=True).returncode == 0)
        if exists:
            code = run([gh, "release", "upload", args.tag, "--repo", args.repo, "--clobber",
                        str(manifest_path), str(binary), str(catalog)], args.dry_run)
            if code == 0:
                code = run([gh, "release", "edit", args.tag, "--repo", args.repo,
                            "--title", title, "--notes", args.notes], args.dry_run)
        else:
            code = run([gh, "release", "create", args.tag, "--repo", args.repo,
                        "--title", title, "--notes", args.notes,
                        str(manifest_path), str(binary), str(catalog)], args.dry_run)
        if code != 0:
            return code

    url = f"https://github.com/{args.repo}/releases/download/{args.tag}/index.json"
    print("\nГотово. URL манифеста:")
    print(url)
    print("\nДля app/gradle.properties:")
    print(f"betaIndexUrl={url}")
    return 0


if __name__ == "__main__":
    if sys.stdout is not None and hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    sys.exit(main())
