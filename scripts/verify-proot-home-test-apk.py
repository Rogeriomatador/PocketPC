#!/usr/bin/env python3
"""Verify that a Home Test APK carries the owner-approved PRoot substrate exactly.

Checks that the release asset overlay replaced the repository's NOT_APPROVED
manifest, that every approved native library is packaged byte-for-byte, and
that the policy digests inside the APK match the approval.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import zipfile
from pathlib import Path


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def verify(apk: Path, bundle: Path) -> dict:
    expected_approval = json.loads(
        (bundle / "assets/proot-substrate-approval.json").read_text(encoding="utf-8")
    )
    expected_lock = (bundle / "assets/proot/ARTIFACTS.lock.json").read_bytes()
    with zipfile.ZipFile(apk) as archive:
        names = set(archive.namelist())

        def read(name: str) -> bytes:
            if name not in names:
                raise SystemExit("PROOT_HOME_TEST_APK_MISSING:" + name)
            return archive.read(name)

        approval = json.loads(read("assets/proot-substrate-approval.json").decode("utf-8"))
        if approval != expected_approval:
            raise SystemExit("PROOT_HOME_TEST_APK_APPROVAL_NOT_OVERLAID")
        if approval.get("status") != "APPROVED_HOME_TEST" or approval.get("approved") is not True:
            raise SystemExit("PROOT_HOME_TEST_APK_APPROVAL_STATUS_INVALID")
        if approval["review"].get("deviceAudit") is not False:
            raise SystemExit("PROOT_HOME_TEST_APK_DEVICE_AUDIT_CLAIMED")
        lock = read("assets/proot/ARTIFACTS.lock.json")
        if lock != expected_lock or sha(lock) != approval["artifactLockSha256"]:
            raise SystemExit("PROOT_HOME_TEST_APK_ARTIFACT_LOCK_MISMATCH")
        if sha(read("assets/proot/LOCK.json")) != approval["sourceLockSha256"]:
            raise SystemExit("PROOT_HOME_TEST_APK_SOURCE_LOCK_MISMATCH")
        if sha(read("assets/proot/ARTIFACT_CONTRACT.json")) != approval["artifactContractSha256"]:
            raise SystemExit("PROOT_HOME_TEST_APK_CONTRACT_MISMATCH")
        for artifact in approval["artifacts"]:
            payload = read("lib/arm64-v8a/" + artifact["fileName"])
            if len(payload) != int(artifact["bytes"]) or sha(payload) != artifact["sha256"]:
                raise SystemExit("PROOT_HOME_TEST_APK_LIB_MISMATCH:" + artifact["fileName"])
    return approval


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--bundle", type=Path, required=True)
    args = parser.parse_args()
    verify(args.apk, args.bundle)
    print("PROOT_HOME_TEST_APK_VERIFIED deviceAudit=PENDING_PHYSICAL")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
