#!/usr/bin/env python3
"""Turn an audited PRoot device-validation bundle into an owner-approved Home Test substrate.

The repository keeps app/src/main/assets/proot-substrate-approval.json at NOT_APPROVED.
For Home Test OTA builds the repository owner approved shipping the audited PRoot
build (source, ELF, license and packaging audits pass in CI) before the physical
device audit. This script writes, into the bundle's release asset overlay only:

- assets/proot/ARTIFACTS.lock.json        (artifact lock, promotion approved for Home Test)
- assets/proot-substrate-approval.json    (status APPROVED_HOME_TEST, deviceAudit=false)

It never writes inside the repository.
"""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / "third_party/proot/LOCK.json"
CONTRACT = ROOT / "third_party/proot/ARTIFACT_CONTRACT.json"

HOME_TEST_STATUS = "APPROVED_HOME_TEST"
EXPECTED_ROLES = {
    "proot": ("libproot.so", True),
    "loader64": ("libproot_loader.so", True),
    "libandroid-shmem": ("libandroid-shmem.so", False),
    "libtalloc": ("libtalloc.so", False),
}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def build(bundle: Path, owner_approval: str) -> dict:
    repo = ROOT.resolve()
    bundle = bundle.resolve()
    if bundle == repo or repo in bundle.parents:
        raise SystemExit("HOME_TEST_APPROVAL_REFUSED_INSIDE_REPOSITORY")
    if not owner_approval.strip() or len(owner_approval) > 200:
        raise SystemExit("HOME_TEST_APPROVAL_OWNER_REFERENCE_INVALID")

    manifest_path = bundle / "assets/proot-device-validation.json"
    if not manifest_path.is_file():
        raise SystemExit("HOME_TEST_APPROVAL_VALIDATION_MANIFEST_MISSING")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if manifest.get("status") != "DEVICE_VALIDATION_CANDIDATE":
        raise SystemExit("HOME_TEST_APPROVAL_CANDIDATE_STATUS_INVALID")
    review = manifest.get("review") or {}
    for key in ("sourceAudit", "elfAudit", "licenseAudit", "packagingAudit"):
        if review.get(key) is not True:
            raise SystemExit("HOME_TEST_APPROVAL_AUDIT_MISSING:" + key)
    if manifest.get("sourceLockSha256") != sha256(LOCK):
        raise SystemExit("HOME_TEST_APPROVAL_SOURCE_LOCK_MISMATCH")
    if manifest.get("artifactContractSha256") != sha256(CONTRACT):
        raise SystemExit("HOME_TEST_APPROVAL_CONTRACT_MISMATCH")

    by_role = {item["role"]: item for item in manifest.get("artifacts") or []}
    if set(by_role) != set(EXPECTED_ROLES) or len(manifest["artifacts"]) != len(EXPECTED_ROLES):
        raise SystemExit("HOME_TEST_APPROVAL_ROLE_SET_INVALID")

    artifacts = []
    for role, (file_name, executable) in EXPECTED_ROLES.items():
        item = by_role[role]
        if item.get("fileName") != file_name:
            raise SystemExit("HOME_TEST_APPROVAL_ALIAS_MISMATCH:" + role)
        if bool(item.get("executableRequired")) != executable:
            raise SystemExit("HOME_TEST_APPROVAL_EXECUTABLE_FLAG_MISMATCH:" + role)
        payload = bundle / "jniLibs/arm64-v8a" / file_name
        if not payload.is_file():
            raise SystemExit("HOME_TEST_APPROVAL_ARTIFACT_MISSING:" + role)
        if payload.stat().st_size != int(item["bytes"]) or sha256(payload) != item["sha256"]:
            raise SystemExit("HOME_TEST_APPROVAL_ARTIFACT_MISMATCH:" + role)
        artifacts.append({
            "role": role,
            "fileName": file_name,
            "sha256": item["sha256"],
            "bytes": int(item["bytes"]),
            "executableRequired": executable,
        })

    artifact_lock = {
        "schemaVersion": 1,
        "status": "ARTIFACTS_LOCKED_OWNER_APPROVED_HOME_TEST",
        "sourceLockSha256": sha256(LOCK),
        "artifactContractSha256": sha256(CONTRACT),
        "artifacts": artifacts,
        "audits": {
            "sourceAudit": "PASS_CI",
            "elfAudit": "PASS_CI",
            "licenseAudit": "PASS_CI",
            "packagingAudit": "PASS_CI",
            "deviceAudit": "PENDING_PHYSICAL",
        },
        "promotion": {
            "approved": True,
            "scope": "HOME_TEST_OTA",
            "approvedBy": "repository owner",
            "ownerApprovalReference": owner_approval.strip(),
            "productionStable": False,
        },
    }
    lock_path = bundle / "assets/proot/ARTIFACTS.lock.json"
    lock_path.parent.mkdir(parents=True, exist_ok=True)
    lock_path.write_text(json.dumps(artifact_lock, indent=2) + "\n", encoding="utf-8")

    approval = {
        "schemaVersion": 1,
        "status": HOME_TEST_STATUS,
        "approved": True,
        "sourceLockSha256": sha256(LOCK),
        "artifactContractSha256": sha256(CONTRACT),
        "artifactLockSha256": sha256(lock_path),
        "artifacts": artifacts,
        "review": {
            "sourceAudit": True,
            "elfAudit": True,
            "licenseAudit": True,
            "deviceAudit": False,
        },
    }
    approval_path = bundle / "assets/proot-substrate-approval.json"
    approval_path.write_text(json.dumps(approval, indent=2) + "\n", encoding="utf-8")
    return approval


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", type=Path, required=True)
    parser.add_argument("--owner-approval", required=True)
    args = parser.parse_args()
    build(args.bundle, args.owner_approval)
    print("PROOT_HOME_TEST_APPROVAL_WRITTEN deviceAudit=PENDING_PHYSICAL")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
