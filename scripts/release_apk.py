"""Checks for this project's single-signer, v2 + v3 Android release format."""

import hashlib
import json
import os
import re
import struct
import subprocess
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "vn.tuivoz.app"
UNSIGNED = "unsigned.apk"
MAGIC = b"APK Sig Block 42"
BLOCK_LIMIT = 40 * 1024  # Leaves room for metadata after base64 encoding for workflow_dispatch.


class ReleaseError(Exception):
    pass


def require(condition, message):
    if not condition:
        raise ReleaseError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def is_beta(tag):
    number = r"(?:0|[1-9][0-9]*)"
    match = re.fullmatch(rf"v{number}\.{number}\.{number}(-beta\.[1-9][0-9]*)?", tag)
    require(match, "Expected vMAJOR.MINOR.PATCH or vMAJOR.MINOR.PATCH-beta.N")
    return match[1] is not None


def policy(tag):
    config = json.loads((ROOT / "release/policy.json").read_text())
    require(isinstance(tag, str) and tag == config["tag"], "Tag not approved in release/policy.json")
    beta = is_beta(tag)
    name = config["version_name"]
    require(isinstance(name, str) and (tag == f"v{name}" or (not beta and tag == f"v{name}.0"))
            and type(config["version_code"]) is int
            and config["version_code"] > 0, "Invalid APK version policy")
    require(re.fullmatch("[0-9a-f]{64}", config["certificate_sha256"] or ""),
            "Missing trusted signing certificate SHA-256 in release/policy.json")
    return config


def android(tool, *args, expected=0):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
    require("Pkg.Revision=35.0.0" in (tools / "source.properties").read_text().splitlines(),
            "Android Build Tools 35.0.0 required")
    result = subprocess.run([tools / tool, *args], capture_output=True, text=True, timeout=60)
    require(result.returncode == expected, f"Unexpected {tool} result; check the APK and SDK")
    return result.stdout + result.stderr


def central_directory(data):
    # Only the single-disk, comment-free, non-ZIP64 layout produced by this build.
    require(len(data) >= 22, "Truncated APK")
    magic, disk, start, count, total, size, offset, comment = struct.unpack_from("<4s4H2IH", data, -22)
    require(magic == b"PK\x05\x06" and disk == start == comment == 0 and 0 < count == total < 65535
            and offset + size == len(data) - 22 and data[offset:offset + 4] == b"PK\x01\x02",
            "Unsupported APK ZIP layout")
    return offset


def check_unsigned(path, config):
    data = path.read_bytes()
    offset = central_directory(data)
    require(data[offset - 16:offset] != MAGIC, "Unexpected APK signing block")
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        require(archive.start_dir == offset and len(names) == len(set(names))
                and not any(re.fullmatch(r"META-INF/[^/]+\.(MF|SF|RSA|DSA|EC)", n, re.I) for n in names),
                "Unexpected signature files or ambiguous APK entries")
    result = android("apksigner", "verify", path, expected=1)
    require("Missing META-INF/MANIFEST.MF" in result, "Expected unsigned APK")
    android("zipalign", "-c", "-P", "16", "4", path)
    info = android("aapt2", "dump", "badging", path).splitlines()
    version = f"versionCode='{config['version_code']}' versionName='{config['version_name']}'"
    require(info[0].startswith(f"package: name='{PACKAGE}' {version} ")
            and "minSdkVersion:'26'" in info and "targetSdkVersion:'36'" in info,
            "Wrong package, version or SDK levels")
    manifest = android("aapt2", "dump", "xmltree", path, "--file", "AndroidManifest.xml")
    require(not re.search(r":(?:debuggable|testOnly)\(", manifest), "Debug or test APK")
    return data


def signing_block(signed):
    end = central_directory(signed)
    require(end >= 32 and signed[end - 16:end] == MAGIC, "Missing APK signing block")
    size = struct.unpack_from("<Q", signed, end - 24)[0] + 8
    require(32 <= size <= min(end, BLOCK_LIMIT), "Unsupported signing block size")
    return signed[end - size:end]


def attach(unsigned, block):
    """Copy only the public signing block, preserving every original ZIP entry byte."""
    require(32 <= len(block) <= BLOCK_LIMIT and block.endswith(MAGIC)
            and block[:8] == block[-24:-16] == struct.pack("<Q", len(block) - 8),
            "Invalid signing block")
    # Accept only v2, v3 and optional zero-filled alignment padding. Android's
    # apksigner checks the signatures and certificates, including the v2 fallback.
    cursor = 8
    ids = []
    while cursor < len(block) - 24:
        length, kind = struct.unpack_from("<QI", block, cursor)
        end = cursor + 8 + length
        require(length >= 4 and end <= len(block) - 24, "Malformed signing block entry")
        if kind == 0x42726577:
            require(not any(block[cursor + 12:end]), "Unexpected data in signing padding")
        ids.append(kind)
        cursor = end
    schemes = [0x7109871A, 0xF05368C0]
    require(ids in (schemes, schemes + [0x42726577]), "Unexpected APK signing schemes or metadata")
    offset = central_directory(unsigned)
    # Build Tools 35 aligns the signing block to a 4 KiB page. Only the EOCD
    # central directory pointer changes; the original central directory is intact.
    insert = bytes(-offset % 4096) + block
    return (unsigned[:offset] + insert + unsigned[offset:-6]
            + struct.pack("<I", offset + len(insert)) + unsigned[-2:])


def verify_signed(path, unsigned, config):
    data = path.read_bytes()
    block = signing_block(data)
    require(attach(unsigned, block) == data, "Signed APK differs from the unsigned build")
    android("zipalign", "-c", "-P", "16", "4", path)
    # API 26–27 only understand v2; their verifier warns about the v3 reference.
    for legacy in (False, True):
        flags = ("--min-sdk-version", "26", "--max-sdk-version", "27") if legacy else ("-Werr",)
        report = android("apksigner", "verify", "--verbose", "--print-certs", *flags, path)
        signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: (\w+)$", report, re.M)
        require(signers == [config["certificate_sha256"]] and "Number of signers: 1" in report.splitlines(),
                "Unexpected signing certificate or signer count")
        require("Verified using v2 scheme (APK Signature Scheme v2): true" in report
                and (legacy or "Verified using v3 scheme (APK Signature Scheme v3): true" in report),
                "Expected verified v2 and v3 signatures")
    return block
