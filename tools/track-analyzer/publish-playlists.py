"""Publish playlists.json as a GitHub release asset for the RetroRadio app."""
import argparse
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile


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
    print(" ".join(str(part) for part in command), flush=True)
    if dry_run:
        return 0
    return subprocess.run(command, text=True, encoding="utf-8", errors="replace").returncode


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", default=os.environ.get("GH_REPO", ""), help="owner/repository")
    parser.add_argument("--tag", default="playlists", help="release tag, default: playlists")
    parser.add_argument("--playlists", required=True, type=pathlib.Path)
    parser.add_argument("--title", default="Author playlists")
    parser.add_argument("--notes", default="")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args()

    if not args.repo or "/" not in args.repo:
        parser.error("передайте --repo OWNER/REPO или задайте GH_REPO")
    if not args.playlists.is_file():
        parser.error(f"нет файла {args.playlists}")
    try:
        data = json.loads(args.playlists.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        parser.error(f"не удалось прочитать playlists.json: {error}")
    if not isinstance(data.get("playlists"), list):
        parser.error("в playlists.json нет массива playlists")
    if not data["playlists"]:
        parser.error("playlists.json не содержит подборок")

    gh = find_gh()
    if not gh:
        parser.error("GitHub CLI не найден. Установите gh и выполните gh auth login")
    if not args.dry_run:
        auth = subprocess.run([gh, "auth", "status"], capture_output=True, text=True)
        if auth.returncode != 0:
            print(auth.stdout, file=sys.stderr)
            print(auth.stderr, file=sys.stderr)
            parser.error("GitHub CLI не авторизован. Выполните: gh auth login")

    with tempfile.TemporaryDirectory(prefix="rr-playlists-") as temporary:
        target = pathlib.Path(temporary) / "playlists.json"
        shutil.copy2(args.playlists, target)
        exists = (not args.dry_run and subprocess.run(
            [gh, "release", "view", args.tag, "--repo", args.repo],
            capture_output=True, text=True).returncode == 0)
        if exists:
            code = run([gh, "release", "upload", args.tag, "--repo", args.repo, "--clobber",
                        str(target)], args.dry_run)
            if code == 0:
                code = run([gh, "release", "edit", args.tag, "--repo", args.repo,
                            "--title", args.title, "--notes", args.notes], args.dry_run)
        else:
            code = run([gh, "release", "create", args.tag, "--repo", args.repo,
                        "--title", args.title, "--notes", args.notes, str(target)], args.dry_run)
        if code != 0:
            return code

    url = f"https://github.com/{args.repo}/releases/download/{args.tag}/playlists.json"
    print("\nГотово. URL подборок:")
    print(url)
    print("\nДля app/gradle.properties:")
    print(f"playlistsUrl={url}")
    return 0


if __name__ == "__main__":
    if sys.stdout is not None and hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    sys.exit(main())
