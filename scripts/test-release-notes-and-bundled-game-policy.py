#!/usr/bin/env python3
"""Policy for OTA release notes and the Win64 starter game bundled in the APK."""

from __future__ import annotations

import importlib.util
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
errors: list[str] = []


def read(relative: str) -> str:
    path = ROOT / relative
    if not path.is_file():
        errors.append(f"missing {relative}")
        return ""
    return path.read_text(encoding="utf-8")


def load_feed_module():
    spec = importlib.util.spec_from_file_location(
        "pocketpc_prepare_update_feed",
        ROOT / "scripts" / "prepare-update-feed.py",
    )
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


feed = load_feed_module()

# Release notes shown in the Update Center.
notes_path = ROOT / "updates" / "RELEASE_NOTES.txt"
try:
    notes = feed.read_release_notes(notes_path)
    if not notes:
        errors.append("updates/RELEASE_NOTES.txt is empty")
    if "PASS" in notes:
        errors.append("release notes must not claim PASS evidence")
    if "experimental" not in notes.lower():
        errors.append("release notes must keep the experimental-runtime caveat")
except ValueError as error:
    errors.append(f"release notes invalid: {error}")

for bad in ("a\x00b", "a\x1bb", "x" * (feed.MAX_RELEASE_NOTES_CHARS + 1)):
    try:
        feed.validate_release_notes(bad)
        errors.append(f"validate_release_notes accepted {bad[:12]!r}")
    except ValueError:
        pass
if feed.validate_release_notes("  linha 1\r\nlinha\t2  ") != "linha 1\nlinha\t2":
    errors.append("validate_release_notes did not normalise newlines/whitespace")

publish = read(".github/workflows/publish-home-test-update.yml")
if publish.count("--notes-file updates/RELEASE_NOTES.txt") != 2:
    errors.append("home-test publisher must use RELEASE_NOTES.txt for release and feed")
if "private source revision $SOURCE_SHA\" \\" in publish:
    errors.append("home-test feed still uses placeholder notes")

# Bundled starter game.
build_script = read("scripts/build-pocket-mines.py")
kotlin = read("app/src/main/java/dev/pocketpc/core/runtime/PcStarterContent.kt")
gradle = read("app/build.gradle.kts")
ci = read(".github/workflows/android-ci.yml")

if 'NAME = "pocket-mines-win64.exe"' not in build_script:
    errors.append("build-pocket-mines.py output name changed; update BundledPcGames")
if 'POCKET_MINES_FILE_NAME = "pocket-mines-win64.exe"' not in kotlin:
    errors.append("BundledPcGames file name does not match the build script")
if 'ASSET_DIRECTORY = "pc-games"' not in kotlin:
    errors.append("BundledPcGames asset directory changed")
if '"pocketpc.bundledGamesDir"' not in gradle:
    errors.append("Gradle must take the bundled game directory as an explicit property")
for workflow_name, text in (("android-ci", ci), ("publish-home-test-update", publish)):
    if "-Ppocketpc.bundledGamesDir=" not in text:
        errors.append(f"{workflow_name} does not bundle the starter game")
    if 'sha256sum --check pocket-mines-win64.exe.sha256' not in text:
        errors.append(f"{workflow_name} does not verify the starter game digest")
if "improve/alpha22-desktop-continuity" not in ci.split("jobs:")[0]:
    errors.append("Android CI must run for PRs into the Home Test branch")

committed = ROOT / "app" / "src" / "main" / "assets" / "pc-games"
if committed.exists():
    errors.append("compiled starter games must not be committed under app/src/main/assets")

card = read("app/src/main/java/dev/pocketpc/core/ui/PcStarterContentCard.kt")
if "BundledPcGames.verify(" not in card:
    errors.append("starter game install must verify SHA-256 before copying")
if "PocketDriveDirectory.GAMES" not in card:
    errors.append("starter game must install into P:\\Games")

# Roblox: never promise the Windows Player.
if "WINDOWS_PLAYER_BLOCKED_UNDER_WINE = true" not in kotlin:
    errors.append("Roblox publisher anti-cheat block must stay recorded")
if '"com.roblox.client"' not in kotlin:
    errors.append("Roblox Android package changed")

if errors:
    print("RELEASE_NOTES_AND_BUNDLED_GAME_POLICY_FAILED", file=sys.stderr)
    for error in errors:
        print(f"- {error}", file=sys.stderr)
    raise SystemExit(1)

print("RELEASE_NOTES_AND_BUNDLED_GAME_POLICY_OK")
