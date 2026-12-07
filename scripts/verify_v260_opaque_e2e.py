#!/usr/bin/env python3
"""Standalone fail-closed opaque-box static & APK binary verifier for Fabushi Android v2.7.0.

Pure Python 3 standard library only (zero third-party dependencies).
Supports three modes:
  - --mode=static [--repo-root=<path>] [--json]
  - --mode=apk --apk-dir=<path> [--tag=<tag>] [--version=<ver>] [--version-code=<vc>]
               [--expected-repo=<owner/repo>] [--allow-partial-variants] [--json]
  - --self-test [--verbose]

Exit codes:
  0: All executed checks passed.
  1: One or more checks failed.
  2: Invalid CLI arguments or missing/invalid target directory.
"""

from __future__ import annotations

import argparse
import ast
import dataclasses
import hashlib
import io
import json
import lzma
import os
import re
import struct
import subprocess
import sys
import tempfile
import tomllib
import unittest
import warnings
import xml.etree.ElementTree as ET
import zipfile
import zlib
from pathlib import Path
from typing import Any

# ---------------------------------------------------------------------------
# Constants & Canonical Contracts
# ---------------------------------------------------------------------------

TARGET_VERSION_NAME = "2.7.0"
TARGET_VERSION_CODE = 20700
TARGET_DESKTOP_PARITY_VERSION = "2.7.1"
TARGET_DESKTOP_PARITY_COMMIT = "f4dbe5462d"
CANONICAL_REPOSITORY = "fabushiandroid/fabushi-android"
MAX_MANIFEST_BYTES = 128 * 1024  # 128 KiB (matches AndroidUpdateViewModel.MAX_MANIFEST_BYTES)
MAX_APK_BYTES = 768 * 1024 * 1024  # 768 MiB (matches AndroidUpdateViewModel.MAX_APK_BYTES)

_SEMVER_CORE_RE = re.compile(r"^([0-9]+)\.([0-9]+)\.([0-9]+)\Z")
_SEMVER_META_RE = re.compile(r"^[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*\Z")
_SAFE_TAG_OR_VERSION_RE = re.compile(r"^[0-9A-Za-z.+-]+\Z")
_SUPPORTED_TAG_RE = re.compile(r"^(?:android-)?v[0-9]")
_REPOSITORY_RE = re.compile(r"^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+\Z")
_POSITIVE_ASCII_INT_RE = re.compile(r"^[1-9][0-9]*\Z")
_APK_FILENAME_RE = re.compile(r"^[A-Za-z0-9._-]+\.apk\Z")
_SHA256_HEX_RE = re.compile(r"^[a-f0-9]{64}\Z")
_SHA256SUMS_LINE_RE = re.compile(r"^([a-f0-9]{64})  ([A-Za-z0-9._-]+)\Z")

_MIN_VERSION_CODE = 20000
_MAX_VERSION_CODE = 2_147_483_647

# ELF64 constants
_ELF_MAGIC = b"\x7fELF"
_ELFCLASS64 = 2
_ELFDATA2LSB = 1
_ELF_ET_EXEC = 2
_ELF_ET_DYN = 3
_ELF_EM_X86_64 = 62
_ELF_EM_AARCH64 = 183
_ELF_PT_LOAD = 1
_ELF64_EHDR_SIZE = 64
_ELF64_PHDR_MIN_SIZE = 56
_PAGE_ALIGN_16KB = 0x4000

# Binary format magics
_XZ_MAGIC = b"\xfd7zXZ\x00"
_AXML_MAGIC = b"\x03\x00\x08\x00"
_DEX_MAGIC = b"dex\n"
_ZIP_CDH_MAGIC = b"PK\x01\x02"
_ZIP_LFH_MAGIC = b"PK\x03\x04"
_ZIP_EOCD_MAGIC = b"PK\x05\x06"
_ZIP_Z64_EOCD_MAGIC = b"PK\x06\x06"
_ZIP_Z64_LOCATOR_MAGIC = b"PK\x06\x07"
_ZIP_DD_MAGIC = b"PK\x07\x08"
_ZIP_FORBIDDEN_ENC_MASK = 0x2041  # 0x0001 traditional enc, 0x0040 strong enc, 0x2000 masked header

_ANDROID_XML_NS = "http://schemas.android.com/apk/res/android"
_TOOLS_XML_NS = "http://schemas.android.com/tools"
_ANDROID_NAME_ATTR = f"{{{_ANDROID_XML_NS}}}name"
_TOOLS_NODE_ATTR = f"{{{_TOOLS_XML_NS}}}node"

_KT_DECL_MODIFIERS = frozenset(
    {
        "public",
        "private",
        "protected",
        "internal",
        "override",
        "open",
        "final",
        "abstract",
        "inline",
        "noinline",
        "crossinline",
        "tailrec",
        "operator",
        "infix",
        "external",
        "expect",
        "actual",
        "suspend",
    }
)

# Protected MiniApp WebMCP capability contract (AND-GD-03)
_CANONICAL_CAPABILITY_PREFIXES = frozenset(
    {
        "compat",
        "config",
        "diagnostics",
        "hotspot",
        "offline",
        "platform",
        "scan",
        "selection",
        "state",
        "transfer",
        "update",
    }
)

_FORBIDDEN_TRACKED_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (".agents/", re.compile(r"^\.agents(?:/|$)")),
    ("coordination markdown", re.compile(r"^(?:PROJECT|TEST_INFRA|TEST_READY)\.md\Z")),
    ("generated libmahayana_app_host.so", re.compile(r"(?:^|/)libmahayana_app_host\.so\Z")),
    ("release-signing/", re.compile(r"^release-signing(?:/|$)")),
    ("dist/", re.compile(r"^dist(?:/|$)")),
    ("signing keystore", re.compile(r"\.(?:jks|keystore|p12|pfx)\Z", re.IGNORECASE)),
    ("fabushi-ci-session.json", re.compile(r"(?:^|/)fabushi-ci-session\.json\Z")),
)

_REQUIRED_GITIGNORE_RULES = (
    "libmahayana_app_host.so",
    "*.keystore",
    "*.jks",
    "*.p12",
    "release-signing/",
    "dist/",
    "**/target/",
)

_REQUIRED_UPDATE_MANIFEST_KEYS = frozenset(
    {
        "schemaVersion",
        "repository",
        "tag",
        "version",
        "versionCode",
        "apk",
        "sha256",
        "size",
    }
)

_APK_ELF_SPECS: tuple[tuple[str, int, frozenset[int]], ...] = (
    ("lib/arm64-v8a/libmahayana_app_host.so", _ELF_EM_AARCH64, frozenset({_ELF_ET_DYN})),
    ("lib/x86_64/libmahayana_app_host.so", _ELF_EM_X86_64, frozenset({_ELF_ET_DYN})),
    ("lib/arm64-v8a/libmikarun.so", _ELF_EM_AARCH64, frozenset({_ELF_ET_DYN})),
    ("lib/arm64-v8a/libproot.so", _ELF_EM_AARCH64, frozenset({_ELF_ET_DYN})),
    (
        "lib/arm64-v8a/libproot_loader.so",
        _ELF_EM_AARCH64,
        frozenset({_ELF_ET_EXEC, _ELF_ET_DYN}),
    ),
)

_COMMITTED_MIKA_ELF_SPECS: tuple[tuple[str, int, frozenset[int]], ...] = (
    (
        "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libmikarun.so",
        _ELF_EM_AARCH64,
        frozenset({_ELF_ET_DYN}),
    ),
    (
        "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot.so",
        _ELF_EM_AARCH64,
        frozenset({_ELF_ET_DYN}),
    ),
    (
        "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot_loader.so",
        _ELF_EM_AARCH64,
        frozenset({_ELF_ET_EXEC, _ELF_ET_DYN}),
    ),
)


@dataclasses.dataclass(frozen=True)
class CheckResult:
    check_id: str
    passed: bool
    detail: str

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.check_id,
            "status": "PASS" if self.passed else "FAIL",
            "detail": self.detail,
        }


# ---------------------------------------------------------------------------
# Version, Repository & Hash Utilities
# ---------------------------------------------------------------------------


def validate_tag_or_version_chars(value: str, label: str = "Tag or version") -> str:
    if not isinstance(value, str) or not value:
        raise ValueError(f"{label} must not be empty.")
    if (
        not _SAFE_TAG_OR_VERSION_RE.match(value)
        or ".." in value
        or value.startswith(".")
        or value.endswith(".")
    ):
        raise ValueError(f"{label} {value!r} contains invalid characters.")
    return value


def validate_repository_slug(repository: str) -> str:
    if not isinstance(repository, str) or not _REPOSITORY_RE.match(repository):
        raise ValueError(f"Invalid repository slug {repository!r}: expected 'OWNER/REPO'.")
    owner, repo = repository.split("/", 1)
    if owner in {".", ".."} or repo in {".", ".."}:
        raise ValueError(f"Invalid repository slug {repository!r}: '.'/'..' segments forbidden.")
    return repository


def normalize_version_string(tag_or_version: str) -> str:
    raw = validate_tag_or_version_chars(tag_or_version, "Tag or version")
    if raw.startswith("android-"):
        raw = raw[len("android-") :]
    if raw.startswith("v"):
        raw = raw[1:]
    if not raw:
        raise ValueError(f"Tag {tag_or_version!r} has empty version after stripping prefix.")
    return raw


def compute_version_code(tag_or_version: str) -> int:
    """Derive monotonic Android versionCode = MAJOR * 10000 + MINOR * 100 + PATCH."""
    normalized = normalize_version_string(tag_or_version)

    if "+" in normalized:
        normalized, build_meta = normalized.split("+", 1)
        if not build_meta or not _SEMVER_META_RE.match(build_meta):
            raise ValueError(f"Invalid build metadata in {tag_or_version!r}.")

    if "-" in normalized:
        core, prerelease = normalized.split("-", 1)
        if not prerelease or not _SEMVER_META_RE.match(prerelease):
            raise ValueError(f"Invalid prerelease suffix in {tag_or_version!r}.")
    else:
        core = normalized

    match = _SEMVER_CORE_RE.match(core)
    if not match:
        raise ValueError(
            f"Invalid semver {tag_or_version!r}: expected [android-][v]MAJOR.MINOR.PATCH."
        )

    major_s, minor_s, patch_s = match.groups()
    for label, part in (("MAJOR", major_s), ("MINOR", minor_s), ("PATCH", patch_s)):
        if len(part) > 1 and part.startswith("0"):
            raise ValueError(f"Leading zeros forbidden in {label} of {tag_or_version!r}.")
        if len(part) > 10:
            raise ValueError(f"{label} component of {tag_or_version!r} out of bounds.")

    major = int(major_s, 10)
    minor = int(minor_s, 10)
    patch = int(patch_s, 10)

    if major < 2:
        raise ValueError(f"MAJOR version in {tag_or_version!r} must be >= 2.")
    if not (0 <= minor <= 99):
        raise ValueError(f"MINOR version in {tag_or_version!r} must be in 0..99.")
    if not (0 <= patch <= 99):
        raise ValueError(f"PATCH version in {tag_or_version!r} must be in 0..99.")

    code = major * 10000 + minor * 100 + patch
    if code < _MIN_VERSION_CODE or code > _MAX_VERSION_CODE:
        raise ValueError(f"Derived versionCode {code} is out of Android bounds.")
    return code


def parse_strict_positive_int(raw: str, label: str) -> int:
    if not isinstance(raw, str) or not _POSITIVE_ASCII_INT_RE.match(raw):
        raise ValueError(f"{label} {raw!r} must be a positive base-10 ASCII integer.")
    if len(raw) > 10:
        raise ValueError(f"{label} ({len(raw)} digits) exceeds Android 32-bit signed max.")
    value = int(raw, 10)
    if value > _MAX_VERSION_CODE:
        raise ValueError(f"{label} {value} exceeds Android 32-bit signed max.")
    return value


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


# ---------------------------------------------------------------------------
# Binary ELF64 16KB Alignment Parser
# ---------------------------------------------------------------------------


def verify_elf64_16kb(
    buf: bytes,
    *,
    expected_machine: int,
    allowed_types: frozenset[int],
    label: str,
) -> tuple[bool, str]:
    """Validate 64-bit little-endian ELF header, ABI, type, and 16KB PT_LOAD alignment."""
    if len(buf) < _ELF64_EHDR_SIZE:
        return False, f"{label}: truncated ELF header ({len(buf)} < {_ELF64_EHDR_SIZE} bytes)"
    if buf[0:4] != _ELF_MAGIC:
        return False, f"{label}: invalid ELF magic {buf[0:4]!r}"
    if buf[4] != _ELFCLASS64:
        return False, f"{label}: EI_CLASS={buf[4]} (expected ELFCLASS64={_ELFCLASS64})"
    if buf[5] != _ELFDATA2LSB:
        return False, f"{label}: EI_DATA={buf[5]} (expected ELFDATA2LSB={_ELFDATA2LSB})"

    e_type, e_machine = struct.unpack_from("<HH", buf, 16)
    if e_type not in allowed_types:
        expected_str = "/".join(str(t) for t in sorted(allowed_types))
        return False, f"{label}: e_type={e_type} not in allowed {{{expected_str}}}"
    if e_machine != expected_machine:
        return False, f"{label}: e_machine={e_machine} (expected {expected_machine})"

    (e_phoff,) = struct.unpack_from("<Q", buf, 32)
    e_phentsize, e_phnum = struct.unpack_from("<HH", buf, 54)
    if e_phoff < _ELF64_EHDR_SIZE:
        return False, f"{label}: e_phoff={e_phoff} < {_ELF64_EHDR_SIZE}"
    if e_phentsize < _ELF64_PHDR_MIN_SIZE:
        return False, f"{label}: e_phentsize={e_phentsize} < {_ELF64_PHDR_MIN_SIZE}"
    if e_phnum == 0:
        return False, f"{label}: e_phnum=0 (no program headers)"

    phdr_table_end = e_phoff + e_phnum * e_phentsize
    if phdr_table_end > len(buf):
        return (
            False,
            f"{label}: program header table overflows file ({phdr_table_end} > {len(buf)})",
        )

    load_alignments: list[int] = []
    for idx in range(e_phnum):
        ph_off = e_phoff + idx * e_phentsize
        (p_type,) = struct.unpack_from("<I", buf, ph_off)
        if p_type != _ELF_PT_LOAD:
            continue
        (p_align,) = struct.unpack_from("<Q", buf, ph_off + 48)
        if p_align < _PAGE_ALIGN_16KB or (p_align & (p_align - 1)) != 0:
            return (
                False,
                f"{label}: PT_LOAD#{idx} p_align=0x{p_align:x} fails >=0x4000 power-of-2 rule",
            )
        load_alignments.append(p_align)

    if not load_alignments:
        return False, f"{label}: zero PT_LOAD segments"

    align_desc = ",".join(f"0x{a:x}" for a in load_alignments)
    return True, f"{label}: ELF64 e_type={e_type} e_machine={e_machine} PT_LOAD[{align_desc}]"


# ---------------------------------------------------------------------------
# Lexical Comment Strippers & Block/TOML Parsers
# ---------------------------------------------------------------------------


def strip_kotlin_comments(src: str) -> str:
    """Strip Kotlin // line and nested /* ... */ block comments while preserving strings,
    raw triple-quoted strings, char literals, template expressions, and exact line numbers.
    """
    n = len(src)
    i = 0
    out: list[str] = []
    # Stack frames: ("CODE", brace_depth) | ("STRING",) | ("RAW_STRING",)
    stack: list[tuple[str, int]] = [("CODE", 0)]

    while i < n:
        mode, depth = stack[-1]
        ch = src[i]

        if mode == "CODE":
            if ch == "/" and i + 1 < n and src[i + 1] == "/":
                out.append("  ")
                i += 2
                while i < n and src[i] != "\n":
                    out.append(" ")
                    i += 1
                continue

            if ch == "/" and i + 1 < n and src[i + 1] == "*":
                block_depth = 1
                out.append("  ")
                i += 2
                while i < n and block_depth > 0:
                    if src[i] == "/" and i + 1 < n and src[i + 1] == "*":
                        block_depth += 1
                        out.append("  ")
                        i += 2
                    elif src[i] == "*" and i + 1 < n and src[i + 1] == "/":
                        block_depth -= 1
                        out.append("  ")
                        i += 2
                    else:
                        out.append("\n" if src[i] == "\n" else " ")
                        i += 1
                continue

            if src.startswith('"""', i):
                out.append('"""')
                i += 3
                stack.append(("RAW_STRING", 0))
                continue

            if ch == '"':
                out.append('"')
                i += 1
                stack.append(("STRING", 0))
                continue

            if ch == "`":
                out.append("`")
                i += 1
                while i < n:
                    c = src[i]
                    out.append(c)
                    i += 1
                    if c == "`" or c == "\n":
                        break
                continue

            if ch == "'":
                out.append("'")
                i += 1
                while i < n:
                    c = src[i]
                    out.append(c)
                    i += 1
                    if c == "\\" and i < n:
                        out.append(src[i])
                        i += 1
                    elif c == "'" or c == "\n":
                        break
                continue

            if ch == "{" and len(stack) > 1:
                stack[-1] = ("CODE", depth + 1)
                out.append(ch)
                i += 1
                continue

            if ch == "}" and len(stack) > 1:
                out.append(ch)
                i += 1
                if depth == 0:
                    stack.pop()
                else:
                    stack[-1] = ("CODE", depth - 1)
                continue

            out.append(ch)
            i += 1

        elif mode == "STRING":
            if ch == "\\" and i + 1 < n:
                out.append(src[i : i + 2])
                i += 2
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif ch == '"':
                out.append('"')
                i += 1
                stack.pop()
            elif ch == "\n":
                out.append("\n")
                i += 1
                stack.pop()
            else:
                out.append(ch)
                i += 1

        else:  # RAW_STRING
            if ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif src.startswith('"""', i):
                # Consume all consecutive quotes; the last 3 close the raw string.
                j = i
                while j < n and src[j] == '"':
                    j += 1
                out.append(src[i:j])
                i = j
                stack.pop()
            else:
                out.append(ch)
                i += 1

    return "".join(out)


def strip_rust_comments(src: str) -> str:
    """Strip Rust // line and nested /* ... */ block comments preserving strings & lifetimes."""
    n = len(src)
    i = 0
    out: list[str] = []

    while i < n:
        ch = src[i]

        if ch == "/" and i + 1 < n and src[i + 1] == "/":
            out.append("  ")
            i += 2
            while i < n and src[i] != "\n":
                out.append(" ")
                i += 1
            continue

        if ch == "/" and i + 1 < n and src[i + 1] == "*":
            depth = 1
            out.append("  ")
            i += 2
            while i < n and depth > 0:
                if src[i] == "/" and i + 1 < n and src[i + 1] == "*":
                    depth += 1
                    out.append("  ")
                    i += 2
                elif src[i] == "*" and i + 1 < n and src[i + 1] == "/":
                    depth -= 1
                    out.append("  ")
                    i += 2
                else:
                    out.append("\n" if src[i] == "\n" else " ")
                    i += 1
            continue

        # Raw string r"..." / r#"..."# / br#"..."#
        if (ch == "r" or (ch == "b" and i + 1 < n and src[i + 1] == "r")) and (
            i == 0 or not (src[i - 1].isalnum() or src[i - 1] == "_")
        ):
            j = i + (2 if ch == "b" else 1)
            hashes = 0
            while j < n and src[j] == "#":
                hashes += 1
                j += 1
            if j < n and src[j] == '"':
                out.append(src[i : j + 1])
                i = j + 1
                closing = '"' + ("#" * hashes)
                end_pos = src.find(closing, i)
                if end_pos == -1:
                    out.append(src[i:])
                    break
                out.append(src[i : end_pos + len(closing)])
                i = end_pos + len(closing)
                continue

        if ch == '"':
            out.append('"')
            i += 1
            while i < n:
                c = src[i]
                out.append(c)
                i += 1
                if c == "\\" and i < n:
                    out.append(src[i])
                    i += 1
                elif c == '"':
                    break
            continue

        # Rust char literal (distinguished from lifetime 'a / 'static)
        if ch == "'":
            if i + 2 < n and src[i + 1] == "\\":
                end_q = src.find("'", i + 3)
                if end_q != -1 and "\n" not in src[i:end_q] and (end_q - i) <= 12:
                    out.append(src[i : end_q + 1])
                    i = end_q + 1
                    continue
            elif i + 2 < n and src[i + 1] != "\n" and src[i + 2] == "'":
                out.append(src[i : i + 3])
                i += 3
                continue

        out.append(ch)
        i += 1

    return "".join(out)


def mask_kotlin_strings(src: str) -> str:
    """Replace Kotlin string, raw-string, and char literal interiors with spaces while
    preserving quote delimiters, `${ ... }` interpolation code, exact offsets, and line numbers.
    """
    n = len(src)
    i = 0
    out: list[str] = []
    stack: list[tuple[str, int]] = [("CODE", 0)]

    while i < n:
        mode, depth = stack[-1]
        ch = src[i]

        if mode == "CODE":
            if ch == "`":
                out.append("`")
                i += 1
                while i < n:
                    c = src[i]
                    out.append(c)
                    i += 1
                    if c == "`" or c == "\n":
                        break
                continue

            if src.startswith('"""', i):
                out.append('"""')
                i += 3
                stack.append(("RAW_STRING", 0))
                continue

            if ch == '"':
                out.append('"')
                i += 1
                stack.append(("STRING", 0))
                continue

            if ch == "'":
                out.append("'")
                i += 1
                while i < n:
                    c = src[i]
                    i += 1
                    if c == "\\" and i < n:
                        nxt = src[i]
                        out.append(" \n" if nxt == "\n" else "  ")
                        i += 1
                    elif c == "'":
                        out.append("'")
                        break
                    elif c == "\n":
                        out.append("\n")
                        break
                    else:
                        out.append(" ")
                continue

            if ch == "{" and len(stack) > 1:
                stack[-1] = ("CODE", depth + 1)
                out.append(ch)
                i += 1
                continue

            if ch == "}" and len(stack) > 1:
                out.append(ch)
                i += 1
                if depth == 0:
                    stack.pop()
                else:
                    stack[-1] = ("CODE", depth - 1)
                continue

            out.append(ch)
            i += 1

        elif mode == "STRING":
            if ch == "\\" and i + 1 < n:
                nxt = src[i + 1]
                out.append(" \n" if nxt == "\n" else "  ")
                i += 2
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif ch == '"':
                out.append('"')
                i += 1
                stack.pop()
            elif ch == "\n":
                out.append("\n")
                i += 1
                stack.pop()
            else:
                out.append(" ")
                i += 1

        else:  # RAW_STRING
            if ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif src.startswith('"""', i):
                j = i
                while j < n and src[j] == '"':
                    j += 1
                extra = j - i - 3
                if extra > 0:
                    out.append(" " * extra)
                out.append('"""')
                i = j
                stack.pop()
            else:
                out.append("\n" if ch == "\n" else " ")
                i += 1

    return "".join(out)


def _strip_groovy_comments(src: str) -> str:
    """Strip Groovy // line and /* ... */ block comments while preserving '''...''',
    \"\"\"...\"\"\", $/.../$, '...', \"...\", GString ${...} interpolations, exact offsets, and line numbers.
    """
    n = len(src)
    i = 0
    out: list[str] = []
    stack: list[tuple[str, int]] = [("CODE", 0)]

    while i < n:
        mode, depth = stack[-1]
        ch = src[i]

        if mode == "CODE":
            if ch == "/" and i + 1 < n and src[i + 1] == "/":
                out.append("  ")
                i += 2
                while i < n and src[i] != "\n":
                    out.append(" ")
                    i += 1
                continue

            if ch == "/" and i + 1 < n and src[i + 1] == "*":
                out.append("  ")
                i += 2
                while i < n:
                    if src[i] == "*" and i + 1 < n and src[i + 1] == "/":
                        out.append("  ")
                        i += 2
                        break
                    out.append("\n" if src[i] == "\n" else " ")
                    i += 1
                continue

            if src.startswith("'''", i):
                out.append("'''")
                i += 3
                stack.append(("TRIPLE_SINGLE", 0))
                continue

            if src.startswith('"""', i):
                out.append('"""')
                i += 3
                stack.append(("TRIPLE_DOUBLE", 0))
                continue

            if src.startswith("$/", i) and (
                i == 0 or not (src[i - 1].isalnum() or src[i - 1] in "_$")
            ):
                out.append("$/")
                i += 2
                stack.append(("DOLLAR_SLASHY", 0))
                continue

            if ch == "'":
                out.append("'")
                i += 1
                stack.append(("SINGLE", 0))
                continue

            if ch == '"':
                out.append('"')
                i += 1
                stack.append(("DOUBLE", 0))
                continue

            if ch == "{" and len(stack) > 1:
                stack[-1] = ("CODE", depth + 1)
                out.append(ch)
                i += 1
                continue

            if ch == "}" and len(stack) > 1:
                out.append(ch)
                i += 1
                if depth == 0:
                    stack.pop()
                else:
                    stack[-1] = ("CODE", depth - 1)
                continue

            out.append(ch)
            i += 1

        elif mode == "SINGLE":
            if ch == "\\" and i + 1 < n:
                out.append(src[i : i + 2])
                i += 2
            elif ch == "'":
                out.append("'")
                i += 1
                stack.pop()
            elif ch == "\n":
                out.append("\n")
                i += 1
                stack.pop()
            else:
                out.append(ch)
                i += 1

        elif mode == "DOUBLE":
            if ch == "\\" and i + 1 < n:
                out.append(src[i : i + 2])
                i += 2
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif ch == '"':
                out.append('"')
                i += 1
                stack.pop()
            elif ch == "\n":
                out.append("\n")
                i += 1
                stack.pop()
            else:
                out.append(ch)
                i += 1

        elif mode == "TRIPLE_SINGLE":
            if ch == "\\" and i + 1 < n:
                out.append(src[i : i + 2])
                i += 2
            elif src.startswith("'''", i):
                out.append("'''")
                i += 3
                stack.pop()
            else:
                out.append(ch)
                i += 1

        elif mode == "DOLLAR_SLASHY":
            if src.startswith("/$", i):
                out.append("/$")
                i += 2
                stack.pop()
            elif src.startswith("$$", i) or src.startswith("$/", i):
                out.append(src[i : i + 2])
                i += 2
            elif src.startswith("${", i):
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            else:
                out.append(ch)
                i += 1

        else:  # TRIPLE_DOUBLE
            if ch == "\\" and i + 1 < n:
                out.append(src[i : i + 2])
                i += 2
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif src.startswith('"""', i):
                out.append('"""')
                i += 3
                stack.pop()
            else:
                out.append(ch)
                i += 1

    return "".join(out)


def _mask_groovy_strings(src: str) -> str:
    """Replace Groovy '''...''', \"\"\"...\"\"\", $/.../$, '...', and \"...\" literal interiors
    with spaces while preserving quote delimiters, GString ${...} code, exact offsets, and line numbers.
    """
    n = len(src)
    i = 0
    out: list[str] = []
    stack: list[tuple[str, int]] = [("CODE", 0)]

    while i < n:
        mode, depth = stack[-1]
        ch = src[i]

        if mode == "CODE":
            if src.startswith("'''", i):
                out.append("'''")
                i += 3
                stack.append(("TRIPLE_SINGLE", 0))
                continue

            if src.startswith('"""', i):
                out.append('"""')
                i += 3
                stack.append(("TRIPLE_DOUBLE", 0))
                continue

            if src.startswith("$/", i) and (
                i == 0 or not (src[i - 1].isalnum() or src[i - 1] in "_$")
            ):
                out.append("$/")
                i += 2
                stack.append(("DOLLAR_SLASHY", 0))
                continue

            if ch == "'":
                out.append("'")
                i += 1
                stack.append(("SINGLE", 0))
                continue

            if ch == '"':
                out.append('"')
                i += 1
                stack.append(("DOUBLE", 0))
                continue

            if ch == "{" and len(stack) > 1:
                stack[-1] = ("CODE", depth + 1)
                out.append(ch)
                i += 1
                continue

            if ch == "}" and len(stack) > 1:
                out.append(ch)
                i += 1
                if depth == 0:
                    stack.pop()
                else:
                    stack[-1] = ("CODE", depth - 1)
                continue

            out.append(ch)
            i += 1

        elif mode == "SINGLE":
            if ch == "\\" and i + 1 < n:
                nxt = src[i + 1]
                out.append(" \n" if nxt == "\n" else "  ")
                i += 2
            elif ch == "'":
                out.append("'")
                i += 1
                stack.pop()
            elif ch == "\n":
                out.append("\n")
                i += 1
                stack.pop()
            else:
                out.append(" ")
                i += 1

        elif mode == "DOUBLE":
            if ch == "\\" and i + 1 < n:
                nxt = src[i + 1]
                out.append(" \n" if nxt == "\n" else "  ")
                i += 2
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif ch == '"':
                out.append('"')
                i += 1
                stack.pop()
            elif ch == "\n":
                out.append("\n")
                i += 1
                stack.pop()
            else:
                out.append(" ")
                i += 1

        elif mode == "TRIPLE_SINGLE":
            if ch == "\\" and i + 1 < n:
                nxt = src[i + 1]
                out.append(" \n" if nxt == "\n" else "  ")
                i += 2
            elif src.startswith("'''", i):
                out.append("'''")
                i += 3
                stack.pop()
            else:
                out.append("\n" if ch == "\n" else " ")
                i += 1

        elif mode == "DOLLAR_SLASHY":
            if src.startswith("/$", i):
                out.append("/$")
                i += 2
                stack.pop()
            elif src.startswith("$$", i) or src.startswith("$/", i):
                out.append("  ")
                i += 2
            elif src.startswith("${", i):
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            else:
                out.append("\n" if ch == "\n" else " ")
                i += 1

        else:  # TRIPLE_DOUBLE
            if ch == "\\" and i + 1 < n:
                nxt = src[i + 1]
                out.append(" \n" if nxt == "\n" else "  ")
                i += 2
            elif ch == "$" and i + 1 < n and src[i + 1] == "{":
                out.append("${")
                i += 2
                stack.append(("CODE", 0))
            elif src.startswith('"""', i):
                out.append('"""')
                i += 3
                stack.pop()
            else:
                out.append("\n" if ch == "\n" else " ")
                i += 1

    return "".join(out)



def _advance_rust_literal(text: str, i: int) -> int | None:
    """If a Rust raw string, string, or char literal starts at `i`, return index past its end."""
    n = len(text)
    ch = text[i]
    if (ch == "r" or (ch == "b" and i + 1 < n and text[i + 1] == "r")) and (
        i == 0 or not (text[i - 1].isalnum() or text[i - 1] == "_")
    ):
        j = i + (2 if ch == "b" else 1)
        hashes = 0
        while j < n and text[j] == "#":
            hashes += 1
            j += 1
        if j < n and text[j] == '"':
            closing = '"' + ("#" * hashes)
            end_pos = text.find(closing, j + 1)
            return n if end_pos == -1 else end_pos + len(closing)

    if ch == '"':
        j = i + 1
        while j < n:
            c = text[j]
            j += 1
            if c == "\\" and j < n:
                j += 1
            elif c == '"':
                break
        return j

    if ch == "'":
        if i + 2 < n and text[i + 1] == "\\":
            end_q = text.find("'", i + 3)
            if end_q != -1 and "\n" not in text[i:end_q] and (end_q - i) <= 12:
                return end_q + 1
        elif i + 2 < n and text[i + 1] != "\n" and text[i + 2] == "'":
            return i + 3
        # Rust lifetime ('a, 'static) — not a literal
        return None

    return None


def extract_braced_block_at(
    text: str, open_idx: int, *, lang: str = "kotlin"
) -> tuple[str, int] | None:
    """Return `(inner_content, close_brace_idx)` for `{ ... }` starting at `open_idx`."""
    n = len(text)
    if open_idx < 0 or open_idx >= n or text[open_idx] != "{":
        return None

    if lang == "rust":
        depth = 1
        i = open_idx + 1
        while i < n and depth > 0:
            nxt = _advance_rust_literal(text, i)
            if nxt is not None:
                i = nxt
                continue
            ch = text[i]
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    return text[open_idx + 1 : i], i
            i += 1
        return None

    # Language-aware Kotlin brace scanner (handles raw strings, backticks, `${ ... }` templates)
    stack: list[tuple[str, int]] = [("CODE", 1)]
    i = open_idx + 1
    while i < n:
        mode, depth = stack[-1]
        ch = text[i]

        if mode == "CODE":
            if ch == "`":
                i += 1
                while i < n and text[i] not in ("`", "\n"):
                    i += 1
                if i < n and text[i] == "`":
                    i += 1
                continue
            if text.startswith('"""', i):
                i += 3
                stack.append(("RAW_STRING", 0))
                continue
            if ch == '"':
                i += 1
                stack.append(("STRING", 0))
                continue
            if ch == "'":
                i += 1
                while i < n:
                    c = text[i]
                    i += 1
                    if c == "\\" and i < n:
                        i += 1
                    elif c in ("'", "\n"):
                        break
                continue
            if ch == "{":
                stack[-1] = ("CODE", depth + 1)
                i += 1
                continue
            if ch == "}":
                if len(stack) == 1:
                    depth -= 1
                    if depth == 0:
                        return text[open_idx + 1 : i], i
                    stack[-1] = ("CODE", depth)
                else:
                    if depth == 0:
                        stack.pop()
                    else:
                        stack[-1] = ("CODE", depth - 1)
                i += 1
                continue
            i += 1
        elif mode == "STRING":
            if ch == "\\" and i + 1 < n:
                i += 2
            elif ch == "$" and i + 1 < n and text[i + 1] == "{":
                i += 2
                stack.append(("CODE", 0))
            elif ch in ('"', "\n"):
                i += 1
                stack.pop()
            else:
                i += 1
        else:  # RAW_STRING
            if ch == "$" and i + 1 < n and text[i + 1] == "{":
                i += 2
                stack.append(("CODE", 0))
            elif text.startswith('"""', i):
                while i < n and text[i] == '"':
                    i += 1
                stack.pop()
            else:
                i += 1

    return None


def extract_braced_block(
    text: str, anchor_regex: str, *, lang: str = "kotlin", rust_mode: bool = False
) -> str | None:
    """Return the content strictly inside `{ ... }` starting at the `{` ending `anchor_regex`."""
    effective_lang = "rust" if rust_mode else lang
    match = re.search(anchor_regex, text, re.DOTALL)
    if not match:
        return None
    open_idx = text.rfind("{", match.start(), match.end())
    if open_idx == -1:
        return None
    extracted = extract_braced_block_at(text, open_idx, lang=effective_lang)
    return extracted[0] if extracted is not None else None


def _find_matching_paren(text: str, open_idx: int, *, lang: str = "kotlin") -> int | None:
    """Return index of matching `)` for `(` at `open_idx`, skipping strings/raw-strings/chars."""
    n = len(text)
    if open_idx < 0 or open_idx >= n or text[open_idx] != "(":
        return None

    if lang == "rust":
        depth = 1
        i = open_idx + 1
        while i < n and depth > 0:
            nxt = _advance_rust_literal(text, i)
            if nxt is not None:
                i = nxt
                continue
            ch = text[i]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    return i
            i += 1
        return None

    paren_depth = 1
    stack: list[tuple[str, int]] = [("CODE", 0)]
    i = open_idx + 1
    while i < n:
        mode, brace_depth = stack[-1]
        ch = text[i]
        if mode == "CODE":
            if ch == "`":
                i += 1
                while i < n and text[i] not in ("`", "\n"):
                    i += 1
                if i < n and text[i] == "`":
                    i += 1
                continue
            if text.startswith('"""', i):
                i += 3
                stack.append(("RAW_STRING", 0))
                continue
            if ch == '"':
                i += 1
                stack.append(("STRING", 0))
                continue
            if ch == "'":
                i += 1
                while i < n:
                    c = text[i]
                    i += 1
                    if c == "\\" and i < n:
                        i += 1
                    elif c in ("'", "\n"):
                        break
                continue
            if ch == "{" and len(stack) > 1:
                stack[-1] = ("CODE", brace_depth + 1)
                i += 1
                continue
            if ch == "}" and len(stack) > 1:
                if brace_depth == 0:
                    stack.pop()
                else:
                    stack[-1] = ("CODE", brace_depth - 1)
                i += 1
                continue
            if ch == "(":
                paren_depth += 1
            elif ch == ")":
                paren_depth -= 1
                if paren_depth == 0:
                    return i
            i += 1
        elif mode == "STRING":
            if ch == "\\" and i + 1 < n:
                i += 2
            elif ch == "$" and i + 1 < n and text[i + 1] == "{":
                i += 2
                stack.append(("CODE", 0))
            elif ch in ('"', "\n"):
                i += 1
                stack.pop()
            else:
                i += 1
        else:  # RAW_STRING
            if ch == "$" and i + 1 < n and text[i + 1] == "{":
                i += 2
                stack.append(("CODE", 0))
            elif text.startswith('"""', i):
                while i < n and text[i] == '"':
                    i += 1
                stack.pop()
            else:
                i += 1
    return None


def _extract_rust_json_field_expr(block: str, field_name: str) -> str | None:
    """Extract balanced Rust value expression for `"<field_name>": <expr>` inside `json!({ ... })`."""
    match = re.search(rf'"{re.escape(field_name)}"\s*:\s*', block)
    if not match:
        return None
    i = match.end()
    n = len(block)
    start = i
    paren_depth = 0
    brace_depth = 0
    bracket_depth = 0

    while i < n:
        nxt = _advance_rust_literal(block, i)
        if nxt is not None:
            i = nxt
            continue
        ch = block[i]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            if paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
                break
            if paren_depth > 0:
                paren_depth -= 1
        elif ch == "{":
            brace_depth += 1
        elif ch == "}":
            if paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
                break
            if brace_depth > 0:
                brace_depth -= 1
        elif ch == "[":
            bracket_depth += 1
        elif ch == "]":
            if paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
                break
            if bracket_depth > 0:
                bracket_depth -= 1
        elif ch == "," and paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
            break
        i += 1

    return block[start:i].strip()


def _strip_shell_comments(text: str) -> str:
    """Strip POSIX shell `#` comments outside single/double quotes."""
    cleaned_lines: list[str] = []
    for raw_line in text.splitlines():
        out: list[str] = []
        in_single = False
        in_double = False
        escaped = False
        for idx, ch in enumerate(raw_line):
            if escaped:
                out.append(ch)
                escaped = False
                continue
            if in_single:
                out.append(ch)
                if ch == "'":
                    in_single = False
                continue
            if in_double:
                out.append(ch)
                if ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_double = False
                continue
            if ch == "\\":
                out.append(ch)
                escaped = True
                continue
            if ch == "'":
                in_single = True
                out.append(ch)
                continue
            if ch == '"':
                in_double = True
                out.append(ch)
                continue
            if ch == "#" and (idx == 0 or raw_line[idx - 1] in " \t;|&()"):
                break
            out.append(ch)
        cleaned_lines.append("".join(out))
    return "\n".join(cleaned_lines)


def _format_toml_scalar(value: Any) -> str:
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, (int, float)):
        return str(value)
    if isinstance(value, str):
        return json.dumps(value)
    return json.dumps(value, default=str)


def _flatten_toml_table(
    table: dict[str, Any], prefix: str, sections: dict[str, dict[str, str]]
) -> None:
    stack: list[tuple[dict[str, Any], str]] = [(table, prefix)]
    while stack:
        current_table, current_prefix = stack.pop()
        bucket = sections.setdefault(current_prefix, {})
        nested: list[tuple[dict[str, Any], str]] = []
        for key, val in current_table.items():
            if isinstance(val, dict):
                seg = json.dumps(key) if (key == "" or "." in key or '"' in key) else key
                sub = f"{current_prefix}.{seg}" if current_prefix else seg
                nested.append((val, sub))
            elif isinstance(val, list) and any(isinstance(item, dict) for item in val):
                # Array of tables ([[test]], [[bin]], [[example]], [[bench]]) never bleeds into tables.
                continue
            else:
                bucket[key] = _format_toml_scalar(val)
        for item in reversed(nested):
            stack.append(item)


def parse_toml_sections(text: str) -> dict[str, dict[str, str]]:
    """Strict TOML section -> key -> formatted value parser powered by stdlib `tomllib`."""
    try:
        parsed = tomllib.loads(text)
        sections: dict[str, dict[str, str]] = {"": {}}
        if isinstance(parsed, dict):
            _flatten_toml_table(parsed, "", sections)
        return sections
    except (ValueError, RecursionError):
        return {}


def _line_number_at(text: str, pos: int) -> int:
    return text.count("\n", 0, pos) + 1


def _safe_read_text(
    path: Path, *, label: str, encoding: str = "utf-8", errors: str = "replace"
) -> tuple[str | None, str | None]:
    """Read `path` as text cleanly without raising OSError or UnicodeDecodeError."""
    try:
        if not path.is_file():
            return None, f"missing {label}"
        return path.read_text(encoding=encoding, errors=errors), None
    except (OSError, UnicodeDecodeError) as exc:
        return None, f"unreadable {label}: {exc}"


# ---------------------------------------------------------------------------
# Static Verification Checks (--mode=static: 23 Checks)
# ---------------------------------------------------------------------------


def _check_static_hygiene(repo_root: Path) -> CheckResult:
    check_id = "STATIC-HYGIENE-01"
    try:
        has_git = (repo_root / ".git").exists()
    except OSError as exc:
        return CheckResult(check_id, False, f"cannot inspect {repo_root / '.git'}: {exc}")
    if not has_git:
        return CheckResult(check_id, False, f"{repo_root} is not a git repository (missing .git)")

    paths: set[str] = set()
    for git_args in (
        ["ls-files", "-z"],
        ["diff", "--cached", "--name-only", "-z", "--diff-filter=ACMR"],
    ):
        try:
            proc = subprocess.run(
                ["git", "-C", str(repo_root), *git_args],
                capture_output=True,
                check=False,
            )
        except OSError as exc:
            return CheckResult(check_id, False, f"git execution failed: {exc}")
        if proc.returncode != 0:
            err = proc.stderr.decode("utf-8", errors="replace").strip()
            return CheckResult(
                check_id, False, f"git {' '.join(git_args)} failed (rc={proc.returncode}): {err}"
            )
        for raw_entry in proc.stdout.split(b"\x00"):
            if raw_entry:
                paths.add(raw_entry.decode("utf-8", errors="replace").replace("\\", "/"))

    violations: list[str] = []
    for rel in sorted(paths):
        for label, pattern in _FORBIDDEN_TRACKED_PATTERNS:
            if pattern.search(rel):
                violations.append(f"{rel} ({label})")
                break

    if violations:
        return CheckResult(
            check_id,
            False,
            f"Forbidden tracked/staged files found ({len(violations)}): {', '.join(violations[:10])}",
        )
    return CheckResult(
        check_id,
        True,
        f"Git index & tracked tree clean ({len(paths)} tracked/staged paths verified; untracked ignored)",
    )


def _check_static_gitignore(repo_root: Path) -> CheckResult:
    check_id = "STATIC-GITIGNORE-01"
    gitignore = repo_root / ".gitignore"
    raw_text, err = _safe_read_text(gitignore, label=".gitignore")
    if err is not None or raw_text is None:
        return CheckResult(check_id, False, err or ".gitignore is missing")

    raw_lines = [
        line.strip()
        for line in raw_text.splitlines()
        if line.strip() and not line.strip().startswith("#")
    ]
    active_lines = [line for line in raw_lines if not line.startswith("!")]
    negation_lines = [line for line in raw_lines if line.startswith("!")]

    missing: list[str] = []
    for rule in _REQUIRED_GITIGNORE_RULES:
        if not any(rule in line for line in active_lines):
            missing.append(rule)

    forbidden_negation_patterns: tuple[re.Pattern[str], ...] = (
        re.compile(r"(?:^|/)libmahayana_app_host\.so(?:\Z|/)"),
        re.compile(r"\.(?:keystore|jks|p12|pfx)(?:\Z|/)", re.IGNORECASE),
        re.compile(r"(?:^|/)release-signing(?:/|\Z)"),
        re.compile(r"(?:^|/)dist(?:/|\Z)"),
        re.compile(r"(?:^|/)target(?:/|\Z)"),
    )
    re_included: list[str] = []
    for neg in negation_lines:
        target = neg[1:].strip().lstrip("/")
        if any(pat.search(target) for pat in forbidden_negation_patterns):
            re_included.append(neg)

    problems: list[str] = []
    if missing:
        problems.append(f".gitignore missing active rules: {', '.join(missing)}")
    if re_included:
        problems.append(f".gitignore re-includes forbidden artifacts via negation: {', '.join(re_included)}")
    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id, True, f"All {len(_REQUIRED_GITIGNORE_RULES)} mandatory .gitignore rules active (zero forbidden negations)"
    )


def _check_static_cargo_profile(repo_root: Path) -> CheckResult:
    check_id = "STATIC-CARGO-PROFILE-01"
    cargo_toml = repo_root / "mobile" / "android" / "rust" / "Cargo.toml"
    cargo_raw, cargo_err = _safe_read_text(cargo_toml, label="mobile/android/rust/Cargo.toml")
    if cargo_err is not None or cargo_raw is None:
        return CheckResult(check_id, False, cargo_err or "missing mobile/android/rust/Cargo.toml")
    sections = parse_toml_sections(cargo_raw)
    required_profiles = ("profile.dev", "profile.test", "profile.release")
    expected_kv = {"debug": "0", "strip": '"debuginfo"', "incremental": "false"}
    problems: list[str] = []
    for prof in required_profiles:
        sec = sections.get(prof)
        if sec is None:
            problems.append(f"missing [{prof}]")
            continue
        for k, expected in expected_kv.items():
            actual = sec.get(k)
            if actual != expected:
                problems.append(f"[{prof}].{k}={actual!r} (expected {expected})")
    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id, True, "Cargo [profile.dev/test/release] enforce debug=0, strip=\"debuginfo\", incremental=false"
    )


def _check_static_manifest(repo_root: Path) -> CheckResult:
    check_id = "STATIC-MANIFEST-01"
    android_root = repo_root / "mobile" / "android"
    github_manifest_rel = Path("mobile/android/app/src/githubRelease/AndroidManifest.xml")
    github_manifest_posix = github_manifest_rel.as_posix()
    github_manifest_abs = repo_root / github_manifest_rel

    cur = repo_root
    for part in github_manifest_rel.parts:
        cur = cur / part
        rel_comp = cur.relative_to(repo_root).as_posix()
        try:
            if cur.is_symlink():
                return CheckResult(
                    check_id,
                    False,
                    f"Forbidden symlink on manifest path component: {rel_comp}",
                )
        except OSError as exc:
            return CheckResult(check_id, False, f"Cannot inspect {rel_comp}: {exc}")

    try:
        if not android_root.is_dir():
            return CheckResult(check_id, False, "Missing mobile/android directory")
    except OSError as exc:
        return CheckResult(check_id, False, f"Cannot access mobile/android directory: {exc}")

    try:
        if not github_manifest_abs.is_file():
            return CheckResult(check_id, False, f"Missing {github_manifest_posix}")
    except OSError as exc:
        return CheckResult(check_id, False, f"Cannot access {github_manifest_posix}: {exc}")

    manifests: list[Path] = []
    walk_errors: list[str] = []
    symlink_violations: list[str] = []

    def _on_manifest_walk_error(exc: OSError) -> None:
        err_path = getattr(exc, "filename", None)
        if err_path:
            try:
                rel_err = Path(err_path).relative_to(repo_root).as_posix()
            except ValueError:
                rel_err = str(err_path)
            walk_errors.append(f"{rel_err}: {exc}")
        else:
            walk_errors.append(str(exc))

    for dirpath, dirnames, filenames in os.walk(
        android_root, followlinks=False, onerror=_on_manifest_walk_error
    ):
        kept_dirs: list[str] = []
        for d in sorted(dirnames):
            if d in {"build", ".gradle", ".cxx"}:
                continue
            subdir = Path(dirpath) / d
            try:
                if subdir.is_symlink():
                    symlink_violations.append(subdir.relative_to(repo_root).as_posix())
                    continue
            except OSError as exc:
                walk_errors.append(f"{subdir.relative_to(repo_root).as_posix()}: {exc}")
                continue
            kept_dirs.append(d)
        dirnames[:] = kept_dirs
        if "AndroidManifest.xml" in filenames:
            cand = Path(dirpath) / "AndroidManifest.xml"
            try:
                if cand.is_symlink():
                    symlink_violations.append(cand.relative_to(repo_root).as_posix())
                    continue
            except OSError as exc:
                walk_errors.append(f"{cand.relative_to(repo_root).as_posix()}: {exc}")
                continue
            manifests.append(cand)
    manifests.sort()

    if symlink_violations:
        return CheckResult(
            check_id,
            False,
            f"Forbidden symlink(s) under mobile/android: {', '.join(sorted(symlink_violations)[:10])}",
        )

    if walk_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable directory under mobile/android: {', '.join(walk_errors[:5])}",
        )

    if not manifests:
        return CheckResult(check_id, False, "No source AndroidManifest.xml files discovered")

    perm_name = "android.permission.REQUEST_INSTALL_PACKAGES"
    perm_tags = {"uses-permission", "uses-permission-sdk-23"}
    github_has_perm = False
    github_problems: list[str] = []
    leaked_in: list[str] = []

    for manifest_path in manifests:
        rel = manifest_path.relative_to(repo_root).as_posix()
        try:
            if manifest_path.is_symlink():
                return CheckResult(check_id, False, f"Forbidden symlinked manifest: {rel}")
            tree = ET.parse(manifest_path)
            root = tree.getroot()
            elements = list(root.iter())
        except (ET.ParseError, OSError, RuntimeError, LookupError, ValueError) as exc:
            return CheckResult(check_id, False, f"Malformed or unreadable XML in {rel}: {exc}")

        is_github_manifest = rel == github_manifest_posix
        has_leak = False

        for elem in elements:
            if is_github_manifest:
                if elem.tag not in perm_tags:
                    if elem.tag.split("}", 1)[-1] in perm_tags:
                        if elem.attrib.get(_ANDROID_NAME_ATTR, "").strip() == perm_name:
                            github_problems.append(
                                f"{rel} declares {perm_name} on forbidden XML-namespaced tag {elem.tag!r}"
                            )
                    continue
                android_name = elem.attrib.get(_ANDROID_NAME_ATTR, "").strip()
                unnamespaced_name = elem.attrib.get("name", "").strip()
                node_directives = [
                    attr_v.strip().lower()
                    for attr_k, attr_v in elem.attrib.items()
                    if attr_k == _TOOLS_NODE_ATTR or attr_k.split("}", 1)[-1] == "node"
                ]
                if android_name == perm_name:
                    if any(d in {"remove", "removeall"} for d in node_directives):
                        github_problems.append(
                            f"{rel} strips {perm_name} via tools:node={node_directives!r}"
                        )
                    else:
                        github_has_perm = True
                elif unnamespaced_name == perm_name:
                    github_problems.append(
                        f"{rel} declares {perm_name} without required android: namespace"
                    )
            else:
                tag = elem.tag.split("}", 1)[-1]
                if tag not in perm_tags:
                    continue
                for attr_k, attr_v in elem.attrib.items():
                    if attr_k.split("}", 1)[-1] == "name" and attr_v.strip() == perm_name:
                        has_leak = True
                        break

        if not is_github_manifest and has_leak:
            leaked_in.append(rel)

    problems: list[str] = list(github_problems)
    if not github_has_perm:
        problems.append(f"{github_manifest_posix} missing valid android:name={perm_name}")
    if leaked_in:
        problems.append(f"{perm_name} leaked into: {', '.join(leaked_in)}")
    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        f"{perm_name} strictly isolated to {github_manifest_posix} ({len(manifests)} manifests parsed)",
    )


def _check_static_packaging_flags(repo_root: Path) -> CheckResult:
    check_id = "STATIC-PACKAGING-FLAGS-01"
    app_gradle = repo_root / "mobile" / "android" / "app" / "build.gradle"
    mika_gradle = repo_root / "mobile" / "android" / "mika-agent" / "build.gradle.kts"
    build_sh = repo_root / "scripts" / "build_rust_android.sh"

    problems: list[str] = []

    app_raw, app_err = _safe_read_text(app_gradle, label="mobile/android/app/build.gradle")
    if app_err is not None or app_raw is None:
        problems.append(app_err or "missing mobile/android/app/build.gradle")
    else:
        app_code = _strip_groovy_comments(app_raw)
        def_cfg = extract_braced_block(app_code, r"\bdefaultConfig\s*\{")
        if def_cfg is None or not re.search(
            r"""buildConfigField\s*\(?\s*['"]boolean['"]\s*,\s*['"]GITHUB_UPDATES_ENABLED['"]\s*,\s*['"]false['"]\s*\)?""",
            def_cfg,
        ):
            problems.append("app/build.gradle defaultConfig missing GITHUB_UPDATES_ENABLED=false")

        build_types = extract_braced_block(app_code, r"\bbuildTypes\s*\{")
        gh_block = (
            extract_braced_block(build_types, r"\bgithubRelease\s*\{")
            if build_types is not None
            else None
        )
        if gh_block is None or not re.search(
            r"""buildConfigField\s*\(?\s*['"]boolean['"]\s*,\s*['"]GITHUB_UPDATES_ENABLED['"]\s*,\s*['"]true['"]\s*\)?""",
            gh_block,
        ):
            problems.append("app/build.gradle githubRelease missing GITHUB_UPDATES_ENABLED=true")

        if build_types is not None:
            for non_gh in ("debug", "release"):
                blk = extract_braced_block(build_types, rf"\b{non_gh}\s*\{{")
                if blk and re.search(
                    r"""GITHUB_UPDATES_ENABLED['"]\s*,\s*['"]true['"]""", blk
                ):
                    problems.append(f"app/build.gradle {non_gh} enables GITHUB_UPDATES_ENABLED=true")

        if not re.search(r"""noCompress\s*(?:\+=|\.add\()\s*['"]xz['"]""", app_code):
            problems.append("app/build.gradle missing noCompress += 'xz'")
        if not re.search(r"\buseLegacyPackaging\s*=\s*true\b", app_code):
            problems.append("app/build.gradle missing useLegacyPackaging = true")

    mika_raw, mika_err = _safe_read_text(
        mika_gradle, label="mobile/android/mika-agent/build.gradle.kts"
    )
    if mika_err is not None or mika_raw is None:
        problems.append(mika_err or "missing mobile/android/mika-agent/build.gradle.kts")
    else:
        mika_code = strip_kotlin_comments(mika_raw)
        if not re.search(r"""noCompress\s*(?:\+=|\.add\()\s*['"]xz['"]""", mika_code):
            problems.append("mika-agent/build.gradle.kts missing noCompress += \"xz\"")
        if not re.search(r"\buseLegacyPackaging\s*=\s*true\b", mika_code):
            problems.append("mika-agent/build.gradle.kts missing useLegacyPackaging = true")

    sh_raw, sh_err = _safe_read_text(build_sh, label="scripts/build_rust_android.sh")
    if sh_err is not None or sh_raw is None:
        problems.append(sh_err or "missing scripts/build_rust_android.sh")
    else:
        sh_code = _strip_shell_comments(sh_raw)
        if not re.search(
            r"CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS=[^\n]*-Wl,-z,max-page-size=16384(?![0-9A-Za-z_])",
            sh_code,
        ):
            problems.append("build_rust_android.sh missing aarch64 -Wl,-z,max-page-size=16384")
        if not re.search(
            r"CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS=[^\n]*-Wl,-z,max-page-size=16384(?![0-9A-Za-z_])",
            sh_code,
        ):
            problems.append("build_rust_android.sh missing x86_64 -Wl,-z,max-page-size=16384")

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        "GITHUB_UPDATES_ENABLED isolation, noCompress 'xz', useLegacyPackaging=true, and 16KB Rust linker flags verified",
    )


def _check_static_mika_elf(repo_root: Path) -> CheckResult:
    check_id = "STATIC-MIKA-ELF-01"
    problems: list[str] = []
    verified: list[str] = []
    for rel, machine, allowed_types in _COMMITTED_MIKA_ELF_SPECS:
        path = repo_root / rel
        try:
            if not path.is_file():
                problems.append(f"missing {rel}")
                continue
            raw_bytes = path.read_bytes()
        except OSError as exc:
            problems.append(f"{rel}: unreadable ({exc})")
            continue
        ok, msg = verify_elf64_16kb(
            raw_bytes,
            expected_machine=machine,
            allowed_types=allowed_types,
            label=path.name,
        )
        if not ok:
            problems.append(msg)
        else:
            verified.append(msg)
    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(check_id, True, " | ".join(verified))


def _check_static_mika_rootfs(repo_root: Path) -> CheckResult:
    check_id = "STATIC-MIKA-ROOTFS-01"
    rootfs = repo_root / "mobile" / "android" / "mika-agent" / "src" / "main" / "assets" / "runtime" / "rootfs.tar.xz"
    packages = repo_root / "mobile" / "android" / "mika-agent" / "src" / "main" / "assets" / "runtime" / "packages.json"

    problems: list[str] = []
    rootfs_size = 0
    try:
        if not rootfs.is_file():
            problems.append("missing rootfs.tar.xz")
        else:
            rootfs_size = rootfs.stat().st_size
            if rootfs_size <= 0:
                problems.append("rootfs.tar.xz is empty (0 bytes)")
            else:
                with rootfs.open("rb") as fh:
                    head = fh.read(len(_XZ_MAGIC))
                if head != _XZ_MAGIC:
                    problems.append(f"rootfs.tar.xz invalid XZ magic {head!r}")
    except OSError as exc:
        problems.append(f"rootfs.tar.xz unreadable: {exc}")

    pkg_raw, pkg_err = _safe_read_text(
        packages, label="packages.json", encoding="utf-8", errors="strict"
    )
    if pkg_err is not None or pkg_raw is None:
        problems.append(pkg_err or "missing packages.json")
    else:
        try:
            parsed = json.loads(pkg_raw)
            if not isinstance(parsed, dict) or not parsed:
                problems.append("packages.json must be a non-empty JSON object")
        except (ValueError, UnicodeDecodeError, OSError, RecursionError) as exc:
            problems.append(f"packages.json invalid JSON: {exc}")

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        f"rootfs.tar.xz ({rootfs_size} bytes, valid XZ magic) & packages.json (valid JSON object) verified",
    )


_DYNAMIC_LOOKUP_RE = re.compile(
    r"^(?:"
    r"(?:project\s*\.\s*)?findProperty\s*\("
    r"|(?:project\s*\.\s*)?providers\s*\.\s*(?:gradleProperty|environmentVariable|systemProperty)\s*\("
    r"|System\s*\.\s*(?:getenv|getProperty)\s*\("
    r"|(?:project\s*\.\s*)?properties\s*\["
    r")"
)


def _find_balanced_close(masked: str, open_idx: int, open_ch: str, close_ch: str) -> int | None:
    """Find matching `close_ch` for `open_ch` at `open_idx` on string-masked, comment-stripped code."""
    n = len(masked)
    if open_idx < 0 or open_idx >= n or masked[open_idx] != open_ch:
        return None
    depth = 1
    i = open_idx + 1
    while i < n:
        ch = masked[i]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return None


def _scan_expr_span(masked: str, start_idx: int) -> tuple[int, int]:
    """Scan a Groovy/Kotlin RHS expression span on comment-stripped, string-masked code,
    capturing balanced `()`/`[]`/`{}` and multiline `.`/`?.`/`?:`/`&&`/`||`/`+`/`-`/`*`/`/`/`%` continuations.
    """
    n = len(masked)
    i = _skip_ws(masked, start_idx)
    expr_start = i
    paren_depth = 0
    brace_depth = 0
    bracket_depth = 0

    while i < n:
        ch = masked[i]
        if ch == "(":
            paren_depth += 1
            i += 1
            continue
        if ch == ")":
            if paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
                break
            if paren_depth > 0:
                paren_depth -= 1
            i += 1
            continue
        if ch == "[":
            bracket_depth += 1
            i += 1
            continue
        if ch == "]":
            if paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
                break
            if bracket_depth > 0:
                bracket_depth -= 1
            i += 1
            continue
        if ch == "{":
            brace_depth += 1
            i += 1
            continue
        if ch == "}":
            if paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
                break
            if brace_depth > 0:
                brace_depth -= 1
            i += 1
            continue
        if ch == ";" and paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
            break
        if ch == "\n" and paren_depth == 0 and brace_depth == 0 and bracket_depth == 0:
            prev = i - 1
            while prev >= expr_start and masked[prev] in " \t\r\n":
                prev -= 1
            if prev >= expr_start and (
                masked[prev] in ".+-*/%\\"
                or (
                    prev >= expr_start + 1
                    and masked[prev - 1 : prev + 1] in {"?.", "?:", "&&", "||"}
                )
            ):
                i += 1
                continue
            nxt = _skip_ws(masked, i + 1)
            if nxt < n and (
                masked[nxt] in ".+-*/%"
                or masked.startswith(("?.", "?:", "&&", "||"), nxt)
            ):
                i += 1
                continue
            break
        i += 1

    expr_end = i
    while expr_end > expr_start and masked[expr_end - 1] in " \t\r\n":
        expr_end -= 1
    return expr_start, expr_end


def _peel_wrapped_gradle_expr(
    raw: str, masked: str, allowed_suffix_re: re.Pattern[str]
) -> tuple[str, str, bool]:
    """Symmetrically unwrap balanced outer `( ... )` groups followed ONLY by clean conversion suffixes."""
    def _trim_pair(r_s: str, m_s: str) -> tuple[str, str]:
        l_idx = 0
        r_idx = len(m_s)
        while l_idx < r_idx and m_s[l_idx] in " \t\r\n":
            l_idx += 1
        while r_idx > l_idx and m_s[r_idx - 1] in " \t\r\n":
            r_idx -= 1
        return r_s[l_idx:r_idx], m_s[l_idx:r_idx]

    cur_raw, cur_masked = _trim_pair(raw, masked)
    peeled_int_conv = False
    while cur_masked.startswith("("):
        close_p = _find_balanced_close(cur_masked, 0, "(", ")")
        if close_p is None:
            break
        tail = cur_masked[close_p + 1 :]
        if allowed_suffix_re.match(tail) is None:
            break
        if re.search(r"\.\s*(?:toInteger|toInt)\s*\(\s*\)", tail):
            peeled_int_conv = True
        cur_raw, cur_masked = _trim_pair(cur_raw[1:close_p], cur_masked[1:close_p])
    return cur_raw, cur_masked, peeled_int_conv


def _find_last_top_level_elvis(masked: str) -> int | None:
    """Return the index of the last top-level (`paren/brace/bracket == 0`) `?:` in `masked`."""
    n = len(masked)
    paren_depth = 0
    brace_depth = 0
    bracket_depth = 0
    last_idx: int | None = None
    i = 0
    while i < n:
        ch = masked[i]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            if paren_depth == 0:
                return None
            paren_depth -= 1
        elif ch == "{":
            brace_depth += 1
        elif ch == "}":
            if brace_depth == 0:
                return None
            brace_depth -= 1
        elif ch == "[":
            bracket_depth += 1
        elif ch == "]":
            if bracket_depth == 0:
                return None
            bracket_depth -= 1
        elif (
            paren_depth == 0
            and brace_depth == 0
            and bracket_depth == 0
            and masked.startswith("?:", i)
        ):
            last_idx = i
            i += 2
            continue
        i += 1
    if paren_depth != 0 or brace_depth != 0 or bracket_depth != 0:
        return None
    return last_idx


_SAFE_CHAIN_IDENT_RE = re.compile(r"[A-Za-z_][A-Za-z0-9_]*")
_PROVIDER_LOOKUP_RE = re.compile(r"^(?:project\s*\.\s*)?providers\s*\.")
_PROVIDER_UNWRAP_RE = re.compile(
    r"^(?:\?\.|\.)\s*(?:orNull\b(?!\s*[\(\{\[])|getOrNull\s*\(\s*\)(?!\s*[\(\{\[]))"
)


def _segment_has_forbidden_top_level_ops(expr: str) -> bool:
    """Return True if `expr` (string-masked) contains depth-0 arithmetic/concat/logical/ternary ops."""
    n = len(expr)
    p_d = 0
    b_d = 0
    k_d = 0
    i = 0
    while i < n:
        ch = expr[i]
        if ch == "(":
            p_d += 1
        elif ch == ")":
            if p_d == 0:
                return True
            p_d -= 1
        elif ch == "{":
            b_d += 1
        elif ch == "}":
            if b_d == 0:
                return True
            b_d -= 1
        elif ch == "[":
            k_d += 1
        elif ch == "]":
            if k_d == 0:
                return True
            k_d -= 1
        elif p_d == 0 and b_d == 0 and k_d == 0:
            if ch in "+-*/%":
                return True
            if expr.startswith(("==", "!=", "&&", "||"), i):
                return True
            if ch == "?" and not expr.startswith(("?.", "?:"), i):
                return True
        i += 1
    return p_d != 0 or b_d != 0 or k_d != 0


def _has_top_level_comma(expr: str) -> bool:
    """Return True if `expr` (string-masked) contains unbalanced delimiters or a depth-0 comma."""
    p_d = 0
    b_d = 0
    k_d = 0
    for ch in expr:
        if ch == "(":
            p_d += 1
        elif ch == ")":
            if p_d == 0:
                return True
            p_d -= 1
        elif ch == "{":
            b_d += 1
        elif ch == "}":
            if b_d == 0:
                return True
            b_d -= 1
        elif ch == "[":
            k_d += 1
        elif ch == "]":
            if k_d == 0:
                return True
            k_d -= 1
        elif ch == "," and p_d == 0 and b_d == 0 and k_d == 0:
            return True
    return p_d != 0 or b_d != 0 or k_d != 0


def _is_safe_nullable_chain(chain: str, *, allow_provider_unwrap: bool = True) -> bool:
    """Return True iff `chain` (string-masked, comment-stripped) is empty or consists strictly
    of depth-0 `?.` safe-call steps (with balanced `()`/`{}` args/lambdas) or, when permitted,
    an explicit Gradle Provider nullable unwrap (`.orNull` not followed by `(`, or `.getOrNull()`).
    """
    n = len(chain)
    i = _skip_ws(chain, 0)
    unwrap_remaining = allow_provider_unwrap

    while i < n:
        if chain.startswith("?.", i):
            i = _skip_ws(chain, i + 2)
            m_id = _SAFE_CHAIN_IDENT_RE.match(chain, i)
            if m_id is None:
                return False
            i = _skip_ws(chain, m_id.end())
            if i < n and chain[i] == "(":
                close_p = _find_balanced_close(chain, i, "(", ")")
                if close_p is None:
                    return False
                i = _skip_ws(chain, close_p + 1)
            if i < n and chain[i] == "{":
                close_b = _find_balanced_close(chain, i, "{", "}")
                if close_b is None:
                    return False
                i = _skip_ws(chain, close_b + 1)
            continue

        if unwrap_remaining and chain[i] == "." and not chain.startswith("..", i):
            m_unwrap = _PROVIDER_UNWRAP_RE.match(chain[i:])
            if m_unwrap is None:
                return False
            unwrap_remaining = False
            i = _skip_ws(chain, i + m_unwrap.end())
            continue

        return False

    return True


def _validate_elvis_lhs(masked_lhs: str, *, allow_lambda_throw: bool) -> bool:
    """Symmetrical fail-closed Elvis LHS validator for Groovy and Kotlin Gradle build files."""
    n = len(masked_lhs)
    paren_depth = 0
    brace_depth = 0
    bracket_depth = 0
    split_positions: list[int] = []
    i = 0
    while i < n:
        ch = masked_lhs[i]
        if ch == "(":
            paren_depth += 1
        elif ch == ")":
            if paren_depth == 0:
                return False
            paren_depth -= 1
        elif ch == "{":
            brace_depth += 1
        elif ch == "}":
            if brace_depth == 0:
                return False
            brace_depth -= 1
        elif ch == "[":
            bracket_depth += 1
        elif ch == "]":
            if bracket_depth == 0:
                return False
            bracket_depth -= 1
        elif masked_lhs.startswith("?:", i):
            if brace_depth > 0:
                if not allow_lambda_throw:
                    return False
                after_elvis = masked_lhs[i + 2 :].lstrip()
                if re.match(r"throw\b", after_elvis) is None:
                    return False
            elif paren_depth > 0 or bracket_depth > 0:
                return False
            else:
                split_positions.append(i)
            i += 2
            continue
        i += 1

    if paren_depth != 0 or brace_depth != 0 or bracket_depth != 0:
        return False

    segments: list[str] = []
    prev_pos = 0
    for sp in split_positions:
        segments.append(masked_lhs[prev_pos:sp])
        prev_pos = sp + 2
    segments.append(masked_lhs[prev_pos:])

    for seg in segments:
        cur = seg.strip()
        if not cur:
            return False
        outer_chains: list[str] = []
        while True:
            if _segment_has_forbidden_top_level_ops(cur):
                return False
            if cur.startswith("("):
                close_p = _find_balanced_close(cur, 0, "(", ")")
                if close_p is None:
                    return False
                after = cur[close_p + 1 :]
                if _segment_has_forbidden_top_level_ops(after) or not _is_safe_nullable_chain(
                    after, allow_provider_unwrap=True
                ):
                    return False
                if after.strip():
                    outer_chains.append(after)
                cur = cur[1:close_p].strip()
                if not cur:
                    return False
                continue
            break
        m_lookup = _DYNAMIC_LOOKUP_RE.match(cur)
        if m_lookup is None:
            return False
        open_idx = m_lookup.end() - 1
        open_ch = cur[open_idx]
        close_ch = ")" if open_ch == "(" else "]"
        close_call = _find_balanced_close(cur, open_idx, open_ch, close_ch)
        if close_call is None:
            return False
        lookup_arg = cur[open_idx + 1 : close_call]
        if not lookup_arg.strip() or _has_top_level_comma(lookup_arg):
            return False
        tail = cur[close_call + 1 :]
        if _segment_has_forbidden_top_level_ops(tail):
            return False
        chain_parts = [p for p in [tail, *reversed(outer_chains)] if p.strip()]
        full_chain = " ".join(chain_parts)
        if _PROVIDER_LOOKUP_RE.match(cur) is not None:
            fc_start = _skip_ws(full_chain, 0)
            m_unwrap = _PROVIDER_UNWRAP_RE.match(full_chain[fc_start:])
            if m_unwrap is None:
                return False
            rem_chain = full_chain[fc_start + m_unwrap.end() :]
            if not _is_safe_nullable_chain(rem_chain, allow_provider_unwrap=False):
                return False
        else:
            if not _is_safe_nullable_chain(full_chain, allow_provider_unwrap=False):
                return False

    return True


def _check_static_version(repo_root: Path) -> CheckResult:
    check_id = "STATIC-VERSION-01"
    problems: list[str] = []

    expected_vcode = compute_version_code(TARGET_VERSION_NAME)
    if expected_vcode != TARGET_VERSION_CODE:
        return CheckResult(check_id, False, f"Internal formula mismatch: {expected_vcode}")

    def _parse_bounded_gradle_int(raw: str) -> tuple[int | None, str | None]:
        if len(raw) > 10:
            return None, f"oversized integer literal ({len(raw)} digits)"
        if len(raw) > 1 and raw.startswith("0"):
            return None, f"leading-zero / Groovy octal integer literal ({raw!r})"
        try:
            val = int(raw, 10)
        except ValueError as exc:
            return None, str(exc)
        if val <= 0 or val > _MAX_VERSION_CODE:
            return None, f"versionCode out of positive 32-bit range ({val})"
        return val, None

    groovy_vc_suffix_re = re.compile(
        r"^(?:\s*\.\s*(?:toString|toInteger|toInt)\s*\(\s*\))*\s*\Z"
    )
    groovy_vn_suffix_re = re.compile(r"^(?:\s*\.\s*toString\s*\(\s*\))*\s*\Z")
    kotlin_vc_suffix_re = re.compile(r"^(?:\s*\.\s*toInt\s*\(\s*\))*\s*\Z")
    kotlin_vn_suffix_re = re.compile(r"^(?:\s*\.\s*toString\s*\(\s*\))*\s*\Z")

    # 1. mobile/android/app/build.gradle
    app_gradle = repo_root / "mobile" / "android" / "app" / "build.gradle"
    app_raw, app_err = _safe_read_text(app_gradle, label="app/build.gradle")
    if app_err is not None or app_raw is None:
        problems.append(app_err or "missing app/build.gradle")
    else:
        app_code = _strip_groovy_comments(app_raw)
        masked_app = _mask_groovy_strings(app_code)

        dc_spans: list[tuple[int, int]] = []
        extra_dc_spans: list[tuple[int, int]] = []
        unclosed_dc = False
        for dc_m in re.finditer(r"\bdefaultConfig\s*\{", masked_app):
            open_b = dc_m.end() - 1
            close_b = _find_balanced_close(masked_app, open_b, "{", "}")
            if close_b is None:
                unclosed_dc = True
                break
            dc_spans.append((open_b + 1, close_b))

        def _in_any_span(pos: int, spans: list[tuple[int, int]]) -> bool:
            for s_start, s_end in spans:
                if s_start <= pos < s_end:
                    return True
            return False

        if not unclosed_dc:
            for wt_m in re.finditer(
                r"(?<![A-Za-z0-9_])defaultConfig\s*(?:\?\.|\.)\s*(?:with|tap)\s*\{",
                masked_app,
            ):
                if _in_any_span(wt_m.start(), dc_spans):
                    continue
                open_b = wt_m.end() - 1
                close_b = _find_balanced_close(masked_app, open_b, "{", "}")
                if close_b is None:
                    unclosed_dc = True
                    break
                extra_dc_spans.append((open_b + 1, close_b))

        def _collect_gradle_prop_exprs(prop_name: str) -> list[tuple[str, str]]:
            setter_name = "set" + prop_name[0].upper() + prop_name[1:]
            assign_tail = (
                r"(?:"
                r"[ \t]*([+\-*/%]?)=(?!=)"
                r"|(?=[ \t]*\()"
                r"|[ \t]+(?![ \t\r\n]|\Z|[=!<>&|?:,;.\}\]\)+*/%^~]|-(?![0-9])|(?:as|in|instanceof|is|else)\b)"
                r")"
            )
            prop_re = re.compile(
                rf"(?<![A-Za-z0-9_])(?:{re.escape(prop_name)}|{re.escape(setter_name)})\b"
                + assign_tail
            )
            all_blk_spans = dc_spans + extra_dc_spans
            found: list[tuple[str, str]] = []
            for blk_start, blk_end in all_blk_spans:
                blk_raw = app_code[blk_start:blk_end]
                blk_masked = masked_app[blk_start:blk_end]
                min_pos = 0
                for pm in prop_re.finditer(blk_masked):
                    if pm.start() < min_pos:
                        continue
                    e_start, e_end = _scan_expr_span(blk_masked, pm.end())
                    compound_op = pm.group(1) or ""
                    if compound_op:
                        found.append(
                            (
                                f"{compound_op}= {blk_raw[e_start:e_end]}",
                                f"{compound_op}= {blk_masked[e_start:e_end]}",
                            )
                        )
                    else:
                        found.append((blk_raw[e_start:e_end], blk_masked[e_start:e_end]))
                    min_pos = max(pm.end(), e_end)

            dot_prop_re = re.compile(
                rf"(?<![A-Za-z0-9_])defaultConfig\s*(?:\?\.|\.)\s*"
                rf"(?:{re.escape(prop_name)}|{re.escape(setter_name)})\b"
                + assign_tail
            )
            min_out_pos = 0
            for pm in dot_prop_re.finditer(masked_app):
                if pm.start() < min_out_pos or _in_any_span(pm.start(), all_blk_spans):
                    continue
                e_start, e_end = _scan_expr_span(masked_app, pm.end())
                compound_op = pm.group(1) or ""
                if compound_op:
                    found.append(
                        (
                            f"{compound_op}= {app_code[e_start:e_end]}",
                            f"{compound_op}= {masked_app[e_start:e_end]}",
                        )
                    )
                else:
                    found.append((app_code[e_start:e_end], masked_app[e_start:e_end]))
                min_out_pos = max(pm.end(), e_end)
            return found

        if unclosed_dc:
            problems.append("app/build.gradle contains unclosed defaultConfig block")
        elif not dc_spans:
            problems.append("app/build.gradle missing defaultConfig block")
        else:
            vc_exprs = _collect_gradle_prop_exprs("versionCode")
            vn_exprs = _collect_gradle_prop_exprs("versionName")

            app_vc: int | None = None
            app_vc_err: str | None = None
            if len(vc_exprs) > 1:
                app_vc_err = f"duplicate/conflicting versionCode assignments ({len(vc_exprs)})"
            elif len(vc_exprs) == 1:
                vc_raw, vc_masked = vc_exprs[0]
                inner_raw, inner_masked, peeled_int_conv = _peel_wrapped_gradle_expr(
                    vc_raw, vc_masked, groovy_vc_suffix_re
                )
                elvis_idx = _find_last_top_level_elvis(inner_masked)
                raw_vc: str | None = None
                if elvis_idx is not None:
                    lhs_masked = inner_masked[:elvis_idx]
                    rhs_raw = inner_raw[elvis_idx + 2 :].strip()
                    if _validate_elvis_lhs(lhs_masked, allow_lambda_throw=False):
                        elvis_m = re.match(
                            r"""^(?:(['"])([0-9]+)\1|([0-9]+))(?:\s*\.\s*(?:toString|toInteger|toInt)\s*\(\s*\))*\Z""",
                            rhs_raw,
                        )
                        if elvis_m is not None:
                            raw_vc = (
                                elvis_m.group(2)
                                if elvis_m.group(2) is not None
                                else elvis_m.group(3)
                            )
                else:
                    if peeled_int_conv:
                        direct_m = re.match(
                            r"""^(?:([0-9]+)|(['"])([0-9]+)\2)(?:\s*\.\s*(?:toString|toInteger|toInt)\s*\(\s*\))*\Z""",
                            inner_raw,
                        )
                    else:
                        direct_m = re.match(
                            r"""^(?:([0-9]+)(?:\s*\.\s*(?:toInteger|toInt)\s*\(\s*\))?|(['"])([0-9]+)\2\s*\.\s*(?:toInteger|toInt)\s*\(\s*\))\Z""",
                            inner_raw,
                        )
                    if direct_m is not None:
                        raw_vc = (
                            direct_m.group(1)
                            if direct_m.group(1) is not None
                            else direct_m.group(3)
                        )
                if raw_vc is not None:
                    app_vc, app_vc_err = _parse_bounded_gradle_int(raw_vc)

            app_vn: str | None = None
            app_vn_err: str | None = None
            if len(vn_exprs) > 1:
                app_vn_err = f"duplicate/conflicting versionName assignments ({len(vn_exprs)})"
            elif len(vn_exprs) == 1:
                vn_raw, vn_masked = vn_exprs[0]
                inner_raw, inner_masked, _ = _peel_wrapped_gradle_expr(
                    vn_raw, vn_masked, groovy_vn_suffix_re
                )
                elvis_idx = _find_last_top_level_elvis(inner_masked)
                if elvis_idx is not None:
                    lhs_masked = inner_masked[:elvis_idx]
                    rhs_raw = inner_raw[elvis_idx + 2 :].strip()
                    if _validate_elvis_lhs(lhs_masked, allow_lambda_throw=False):
                        elvis_m = re.match(
                            r"""^(?:'([^'\r\n]+)'|"([^"\r\n]+)")(?:\s*\.\s*toString\s*\(\s*\))*\Z""",
                            rhs_raw,
                        )
                        if elvis_m is not None:
                            app_vn = (
                                elvis_m.group(1)
                                if elvis_m.group(1) is not None
                                else elvis_m.group(2)
                            )
                else:
                    direct_m = re.match(
                        r"""^(?:'([^'\r\n]+)'|"([^"\r\n]+)")(?:\s*\.\s*toString\s*\(\s*\))?\Z""",
                        inner_raw,
                    )
                    if direct_m is not None:
                        app_vn = (
                            direct_m.group(1)
                            if direct_m.group(1) is not None
                            else direct_m.group(2)
                        )

            if app_vc_err is not None:
                problems.append(
                    f"app/build.gradle invalid versionCode ({app_vc_err}; expected {TARGET_VERSION_CODE})"
                )
            elif app_vc != TARGET_VERSION_CODE:
                problems.append(
                    f"app/build.gradle versionCode={app_vc!r} (expected {TARGET_VERSION_CODE})"
                )
            if app_vn_err is not None:
                problems.append(
                    f"app/build.gradle invalid versionName ({app_vn_err}; expected {TARGET_VERSION_NAME!r})"
                )
            elif app_vn != TARGET_VERSION_NAME:
                problems.append(
                    f"app/build.gradle versionName={app_vn!r} (expected {TARGET_VERSION_NAME!r})"
                )
            if app_vc is not None and app_vn is not None:
                try:
                    if compute_version_code(app_vn) != app_vc:
                        problems.append(
                            f"app/build.gradle formula mismatch: {app_vn} -> {compute_version_code(app_vn)} != {app_vc}"
                        )
                except ValueError as exc:
                    problems.append(f"app/build.gradle invalid versionName: {exc}")

    # 2. mobile/android/mika-agent/build.gradle.kts
    mika_gradle = repo_root / "mobile" / "android" / "mika-agent" / "build.gradle.kts"
    mika_raw, mika_err = _safe_read_text(mika_gradle, label="mika-agent/build.gradle.kts")
    if mika_err is not None or mika_raw is None:
        problems.append(mika_err or "missing mika-agent/build.gradle.kts")
    else:
        mika_code = strip_kotlin_comments(mika_raw)
        masked_mika = mask_kotlin_strings(mika_code)

        def _extract_mika_single_val(
            val_name: str,
        ) -> tuple[tuple[str, str] | None, str | None]:
            decls = list(re.finditer(rf"\b(val|var)\s+{re.escape(val_name)}\b", masked_mika))
            if not decls:
                return None, None
            if len(decls) > 1:
                return None, f"duplicate/conflicting {val_name} declarations ({len(decls)})"
            decl = decls[0]
            if decl.group(1) != "val":
                return None, f"{val_name} must be immutable 'val', not mutable 'var'"
            eq_m = re.match(
                r"(?:\s*:\s*[A-Za-z0-9_<>?., \t]+)?\s*=(?!=)",
                masked_mika[decl.end() :],
            )
            if eq_m is None:
                return None, f"{val_name} missing '=' initializer"
            eq_end = decl.end() + eq_m.end()
            e_start, e_end = _scan_expr_span(masked_mika, eq_end)
            if _has_custom_kotlin_getter(mika_code, masked_mika, e_end):
                return None, f"{val_name} must not define a custom get() accessor"
            return (mika_code[e_start:e_end], masked_mika[e_start:e_end]), None

        mika_vn: str | None = None
        mika_vn_pair, mika_vn_err = _extract_mika_single_val("resolvedVersionName")
        if mika_vn_pair is not None:
            vn_raw, vn_masked = mika_vn_pair
            inner_raw, inner_masked, _ = _peel_wrapped_gradle_expr(
                vn_raw, vn_masked, kotlin_vn_suffix_re
            )
            elvis_idx = _find_last_top_level_elvis(inner_masked)
            if elvis_idx is not None:
                lhs_masked = inner_masked[:elvis_idx]
                rhs_raw = inner_raw[elvis_idx + 2 :].strip()
                if _validate_elvis_lhs(lhs_masked, allow_lambda_throw=True):
                    vn_m = re.match(
                        r'^"([^"\r\n]+)"(?:\s*\.\s*toString\s*\(\s*\))*\Z',
                        rhs_raw,
                    )
                    if vn_m is not None:
                        mika_vn = vn_m.group(1)
            else:
                vn_m = re.match(
                    r'^"([^"\r\n]+)"(?:\s*\.\s*toString\s*\(\s*\))?\Z',
                    inner_raw,
                )
                if vn_m is not None:
                    mika_vn = vn_m.group(1)

        mika_vc: int | None = None
        mika_vc_pair, mika_vc_err = _extract_mika_single_val("resolvedVersionCode")
        if mika_vc_pair is not None:
            vc_raw, vc_masked = mika_vc_pair
            inner_raw, inner_masked, peeled_int_conv = _peel_wrapped_gradle_expr(
                vc_raw, vc_masked, kotlin_vc_suffix_re
            )
            elvis_idx = _find_last_top_level_elvis(inner_masked)
            raw_mika_vc: str | None = None
            if elvis_idx is not None:
                lhs_masked = inner_masked[:elvis_idx]
                rhs_raw = inner_raw[elvis_idx + 2 :].strip()
                if _validate_elvis_lhs(lhs_masked, allow_lambda_throw=True):
                    if peeled_int_conv:
                        vc_m = re.match(
                            r'^(?:([0-9]+)|"([0-9]+)")(?:\s*\.\s*(?:toString|toInt)\s*\(\s*\))*\Z',
                            rhs_raw,
                        )
                    else:
                        vc_m = re.match(
                            r'^(?:([0-9]+)(?:\s*\.\s*toInt\s*\(\s*\))?|"([0-9]+)"\s*\.\s*toInt\s*\(\s*\))\Z',
                            rhs_raw,
                        )
                    if vc_m is not None:
                        raw_mika_vc = (
                            vc_m.group(1) if vc_m.group(1) is not None else vc_m.group(2)
                        )
            else:
                if peeled_int_conv:
                    vc_m = re.match(
                        r'^(?:([0-9]+)|"([0-9]+)")(?:\s*\.\s*toInt\s*\(\s*\))*\Z',
                        inner_raw,
                    )
                else:
                    vc_m = re.match(
                        r'^(?:([0-9]+)(?:\s*\.\s*toInt\s*\(\s*\))?|"([0-9]+)"\s*\.\s*toInt\s*\(\s*\))\Z',
                        inner_raw,
                    )
                if vc_m is not None:
                    raw_mika_vc = vc_m.group(1) if vc_m.group(1) is not None else vc_m.group(2)
            if raw_mika_vc is not None:
                mika_vc, mika_vc_err = _parse_bounded_gradle_int(raw_mika_vc)

        if mika_vn_err is not None:
            problems.append(
                f"mika-agent/build.gradle.kts invalid resolvedVersionName ({mika_vn_err}; expected {TARGET_VERSION_NAME!r})"
            )
        elif mika_vn != TARGET_VERSION_NAME:
            problems.append(
                f"mika-agent/build.gradle.kts resolvedVersionName fallback={mika_vn!r} (expected {TARGET_VERSION_NAME!r})"
            )
        if mika_vc_err is not None:
            problems.append(
                f"mika-agent/build.gradle.kts invalid resolvedVersionCode fallback ({mika_vc_err}; expected {TARGET_VERSION_CODE})"
            )
        elif mika_vc != TARGET_VERSION_CODE:
            problems.append(
                f"mika-agent/build.gradle.kts resolvedVersionCode fallback={mika_vc!r} (expected {TARGET_VERSION_CODE})"
            )

    # 3. mobile/android/rust/mahayana_android_host/Cargo.toml
    host_cargo = repo_root / "mobile" / "android" / "rust" / "mahayana_android_host" / "Cargo.toml"
    host_cargo_raw, host_cargo_err = _safe_read_text(
        host_cargo, label="mahayana_android_host/Cargo.toml"
    )
    if host_cargo_err is not None or host_cargo_raw is None:
        problems.append(host_cargo_err or "missing mahayana_android_host/Cargo.toml")
    else:
        pkg = parse_toml_sections(host_cargo_raw).get("package", {})
        raw_ver = pkg.get("version")
        raw_lic = pkg.get("license")
        if raw_ver != f'"{TARGET_VERSION_NAME}"':
            problems.append(
                f"mahayana_android_host/Cargo.toml version={raw_ver!r} (expected \"{TARGET_VERSION_NAME}\")"
            )
        if raw_lic != '"Apache-2.0"':
            problems.append(
                f"mahayana_android_host/Cargo.toml license={raw_lic!r} (expected \"Apache-2.0\")"
            )

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        f"Aligned version={TARGET_VERSION_NAME} / versionCode={TARGET_VERSION_CODE} across :app, :mika-agent, and mahayana_android_host (Apache-2.0)",
    )


def _check_static_parity(repo_root: Path) -> CheckResult:
    check_id = "STATIC-PARITY-01"
    lib_rs = repo_root / "mobile" / "android" / "rust" / "mahayana_android_host" / "src" / "lib.rs"
    host_cargo = repo_root / "mobile" / "android" / "rust" / "mahayana_android_host" / "Cargo.toml"

    lib_raw, lib_err = _safe_read_text(lib_rs, label="mahayana_android_host/src/lib.rs")
    if lib_err is not None or lib_raw is None:
        return CheckResult(check_id, False, lib_err or "missing mahayana_android_host/src/lib.rs")

    code = strip_rust_comments(lib_raw)

    block = extract_braced_block(code, r'"feature\.info"\s*=>\s*\{', lang="rust")
    if block is None:
        block = extract_braced_block(
            code,
            r'"feature\.info"\s*=>\s*(?:return\s+)?(?:Ok\s*\(\s*)?(?:serde_json::)?json!\s*\(\s*\{',
            lang="rust",
        )
    if block is None:
        return CheckResult(
            check_id, False, 'Could not locate "feature.info" => { ... } or json!({ ... }) arm in lib.rs'
        )

    problems: list[str] = []

    cargo_ver = None
    cargo_raw, _ = _safe_read_text(host_cargo, label="mahayana_android_host/Cargo.toml")
    if cargo_raw is not None:
        cargo_ver = parse_toml_sections(cargo_raw).get("package", {}).get("version")

    rt_expr = _extract_rust_json_field_expr(block, "runtimeVersion")
    if rt_expr is None:
        problems.append('missing "runtimeVersion" in feature.info')
    else:
        allowed_rt_literals = {TARGET_VERSION_NAME, f"{TARGET_VERSION_NAME}-test"}
        rt_semver_literals = re.findall(
            r'"(v?[0-9]+\.[0-9]+(?:\.[0-9]+)?(?:[-+_][A-Za-z0-9.+_-]+)?)"', rt_expr
        )
        stale_rt_literals = [lit for lit in rt_semver_literals if lit not in allowed_rt_literals]
        has_literals = (
            f'"{TARGET_VERSION_NAME}"' in rt_expr and f'"{TARGET_VERSION_NAME}-test"' in rt_expr
        )
        has_cargo_env = bool(
            re.search(r'env!\s*\(\s*"CARGO_PKG_VERSION"\s*\)', rt_expr)
            and cargo_ver == f'"{TARGET_VERSION_NAME}"'
        )
        if stale_rt_literals:
            problems.append(
                f"runtimeVersion expression contains stale version literal(s): {stale_rt_literals!r}"
            )
        elif not (has_literals or has_cargo_env):
            problems.append(
                f'runtimeVersion expression {rt_expr.strip()!r} does not resolve to "{TARGET_VERSION_NAME}" / "{TARGET_VERSION_NAME}-test"'
            )

    if not re.search(
        rf'"desktopParityVersion"\s*:\s*"{re.escape(TARGET_DESKTOP_PARITY_VERSION)}"', block
    ):
        problems.append(f'desktopParityVersion != "{TARGET_DESKTOP_PARITY_VERSION}"')

    if not re.search(
        rf'"desktopParityCommit"\s*:\s*"{re.escape(TARGET_DESKTOP_PARITY_COMMIT)}"', block
    ):
        problems.append(f'desktopParityCommit != "{TARGET_DESKTOP_PARITY_COMMIT}"')

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        f'feature.info reports runtimeVersion="{TARGET_VERSION_NAME}", desktopParityVersion="{TARGET_DESKTOP_PARITY_VERSION}", desktopParityCommit="{TARGET_DESKTOP_PARITY_COMMIT}"',
    )


def _check_static_updater(repo_root: Path) -> CheckResult:
    check_id = "STATIC-UPDATER-01"
    updater_kt = (
        repo_root
        / "mobile"
        / "android"
        / "app"
        / "src"
        / "main"
        / "java"
        / "com"
        / "ombhrum"
        / "fabushi"
        / "AndroidUpdateViewModel.kt"
    )
    packager_py = repo_root / "scripts" / "package_android_release.py"

    problems: list[str] = []

    updater_raw, updater_err = _safe_read_text(updater_kt, label="AndroidUpdateViewModel.kt")
    if updater_err is not None or updater_raw is None:
        problems.append(updater_err or "missing AndroidUpdateViewModel.kt")
    else:
        code = strip_kotlin_comments(updater_raw)
        canon_match = re.search(
            r'\bconst\s+val\s+CANONICAL_REPOSITORY\s*(?::\s*String\s*)?=\s*"([^"]+)"', code
        )
        canon_ok = bool(canon_match and canon_match.group(1) == CANONICAL_REPOSITORY)
        if not canon_ok:
            actual = canon_match.group(1) if canon_match else None
            problems.append(
                f"CANONICAL_REPOSITORY={actual!r} (expected {CANONICAL_REPOSITORY!r})"
            )

        trusted_head = re.search(
            r"\bval\s+TRUSTED_REPOSITORIES\b[^=]*=\s*setOf\s*(?:<[^>]*>\s*)?\(",
            code,
        )
        trusted_ok = False
        if trusted_head:
            open_p = trusted_head.end() - 1
            close_p = _find_matching_paren(code, open_p, lang="kotlin")
            if close_p is not None:
                trusted_inner = code[open_p + 1 : close_p]
                masked_trusted = mask_kotlin_strings(trusted_inner)
                has_literal_repo = f'"{CANONICAL_REPOSITORY}"' in trusted_inner
                has_const_ref = bool(
                    canon_ok
                    and re.search(r"\b(?:AndroidUpdateValidator\.)?CANONICAL_REPOSITORY\b", masked_trusted)
                )
                trusted_ok = has_literal_repo or has_const_ref
        if not trusted_ok:
            problems.append(f"TRUSTED_REPOSITORIES missing {CANONICAL_REPOSITORY!r}")

        repo_matches = list(
            re.finditer(r"\b(?:const\s+)?val\s+REPOSITORY\s*(?::\s*String\s*)?=\s*([^\n]+)", code)
        )
        repository_ok = False
        if repo_matches:
            all_repo_canonical = True
            for rm in repo_matches:
                rhs = rm.group(1).strip().rstrip(";")
                lit_m = re.match(r'^"([^"]+)"\Z', rhs)
                ref_m = re.match(r"^(?:AndroidUpdateValidator\.)?CANONICAL_REPOSITORY\Z", rhs)
                if lit_m:
                    if lit_m.group(1) != CANONICAL_REPOSITORY:
                        all_repo_canonical = False
                elif ref_m:
                    if not canon_ok:
                        all_repo_canonical = False
                else:
                    all_repo_canonical = False
            repository_ok = all_repo_canonical

        api_match = re.search(r'\bval\s+RELEASES_API\b[^=\n]*=\s*"([^"\n]+)"', code)
        if not api_match:
            problems.append("RELEASES_API constant not found")
        else:
            api_val = api_match.group(1)
            if "fabu-android/fabushi-android" in api_val:
                problems.append(f"RELEASES_API still references stale fabu-android: {api_val!r}")
            direct_prefix = f"https://api.github.com/repos/{CANONICAL_REPOSITORY}/releases"
            repo_var_prefixes = (
                "https://api.github.com/repos/$REPOSITORY/releases",
                "https://api.github.com/repos/${REPOSITORY}/releases",
            )
            canon_var_prefixes = (
                "https://api.github.com/repos/$CANONICAL_REPOSITORY/releases",
                "https://api.github.com/repos/${CANONICAL_REPOSITORY}/releases",
                "https://api.github.com/repos/${AndroidUpdateValidator.CANONICAL_REPOSITORY}/releases",
            )
            if api_val.startswith(direct_prefix):
                api_ok = True
            elif any(api_val.startswith(p) for p in canon_var_prefixes):
                api_ok = canon_ok
                if not api_ok:
                    problems.append(
                        f"RELEASES_API interpolates CANONICAL_REPOSITORY which is not {CANONICAL_REPOSITORY!r}"
                    )
            elif any(api_val.startswith(p) for p in repo_var_prefixes):
                api_ok = repository_ok
                if not api_ok:
                    problems.append(
                        f"RELEASES_API interpolates REPOSITORY which does not resolve to {CANONICAL_REPOSITORY!r}"
                    )
            else:
                api_ok = False
                problems.append(f"RELEASES_API {api_val!r} does not target {CANONICAL_REPOSITORY}")

    packager_raw, packager_err = _safe_read_text(
        packager_py, label="scripts/package_android_release.py"
    )
    if packager_err is not None or packager_raw is None:
        problems.append(packager_err or "missing scripts/package_android_release.py")
    else:
        try:
            tree = ast.parse(packager_raw)
        except (SyntaxError, ValueError, RecursionError, OSError) as exc:
            problems.append(f"package_android_release.py parse error: {exc}")
            tree = None
        if tree is not None:
            const_map: dict[str, str] = {}
            for stmt in tree.body:
                if isinstance(stmt, ast.Assign):
                    is_str_const = isinstance(stmt.value, ast.Constant) and isinstance(
                        stmt.value.value, str
                    )
                    for target in stmt.targets:
                        if isinstance(target, ast.Name):
                            if is_str_const:
                                const_map[target.id] = stmt.value.value  # type: ignore[union-attr]
                            else:
                                const_map.pop(target.id, None)
                elif isinstance(stmt, ast.AnnAssign) and isinstance(stmt.target, ast.Name):
                    if (
                        stmt.value is not None
                        and isinstance(stmt.value, ast.Constant)
                        and isinstance(stmt.value.value, str)
                    ):
                        const_map[stmt.target.id] = stmt.value.value
                    else:
                        const_map.pop(stmt.target.id, None)

            found_default: str | None = None
            found_arg = False
            for node in ast.walk(tree):
                if not isinstance(node, ast.Call):
                    continue
                if isinstance(node.func, ast.Attribute) and node.func.attr == "add_argument":
                    pos_strs = [
                        arg.value
                        for arg in node.args
                        if isinstance(arg, ast.Constant) and isinstance(arg.value, str)
                    ]
                    if "--repository" in pos_strs:
                        found_arg = True
                        for kw in node.keywords:
                            if kw.arg != "default":
                                continue
                            if isinstance(kw.value, ast.Constant) and isinstance(kw.value.value, str):
                                found_default = kw.value.value
                            elif isinstance(kw.value, ast.Name) and kw.value.id in const_map:
                                found_default = const_map[kw.value.id]
            if not found_arg:
                problems.append("package_android_release.py missing --repository CLI argument")
            elif found_default != CANONICAL_REPOSITORY:
                problems.append(
                    f"package_android_release.py --repository default={found_default!r} (expected {CANONICAL_REPOSITORY!r})"
                )

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        f"AndroidUpdateViewModel & package_android_release.py aligned to canonical {CANONICAL_REPOSITORY}",
    )


def _collect_stripped_kotlin_files(
    repo_root: Path,
) -> tuple[list[tuple[str, str]], list[str]]:
    base = (
        repo_root
        / "mobile"
        / "android"
        / "app"
        / "src"
        / "main"
        / "java"
        / "com"
        / "ombhrum"
        / "fabushi"
    )
    read_errors: list[str] = []
    try:
        if not base.is_dir():
            return [], read_errors
    except OSError as exc:
        return [], [f"{base.relative_to(repo_root).as_posix()}: {exc}"]

    kt_paths: list[Path] = []

    def _on_walk_error(exc: OSError) -> None:
        err_path = getattr(exc, "filename", None)
        if err_path:
            try:
                rel_err = Path(err_path).relative_to(repo_root).as_posix()
            except ValueError:
                rel_err = str(err_path)
            read_errors.append(f"{rel_err}: {exc}")
        else:
            read_errors.append(str(exc))

    for dirpath, dirnames, filenames in os.walk(base, onerror=_on_walk_error):
        dirnames.sort()
        for fname in sorted(filenames):
            if fname.endswith(".kt"):
                kt_paths.append(Path(dirpath) / fname)

    kt_paths.sort()
    result: list[tuple[str, str]] = []
    for kt_path in kt_paths:
        rel = kt_path.relative_to(repo_root).as_posix()
        try:
            raw = kt_path.read_text(encoding="utf-8", errors="replace")
        except (OSError, UnicodeDecodeError) as exc:
            read_errors.append(f"{rel}: {exc}")
            continue
        stripped = strip_kotlin_comments(raw)
        result.append((rel, stripped))
    return result, read_errors


def _scan_kotlin_forbidden(
    check_id: str,
    kt_files: list[tuple[str, str]],
    patterns: tuple[tuple[str, re.Pattern[str]], ...],
    pass_msg: str,
    read_errors: tuple[str, ...] | list[str] = (),
) -> CheckResult:
    if read_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable Kotlin source(s) ({len(read_errors)}): {', '.join(read_errors[:5])}",
        )
    if not kt_files:
        return CheckResult(
            check_id, False, "No Kotlin files discovered under app/src/main/java/com/ombhrum/fabushi/"
        )
    hits: list[str] = []
    for rel, code in kt_files:
        for label, pat in patterns:
            for match in pat.finditer(code):
                line_no = _line_number_at(code, match.start())
                hits.append(f"{rel}:{line_no} ({label})")
    if hits:
        return CheckResult(check_id, False, f"Forbidden pattern(s): {', '.join(hits[:10])}")
    return CheckResult(check_id, True, f"{pass_msg} ({len(kt_files)} .kt files scanned)")


def _preceding_kt_modifiers(masked_code: str, fun_start: int) -> set[str]:
    """Collect Kotlin declaration modifiers immediately preceding `fun` at `fun_start`."""
    mods: set[str] = set()
    i = fun_start - 1
    while i >= 0:
        while i >= 0 and masked_code[i] in " \t\r\n":
            i -= 1
        if i < 0:
            break
        if masked_code[i] == ")":
            # Potential @Annotation(...)
            depth = 1
            j = i - 1
            while j >= 0 and depth > 0:
                if masked_code[j] == ")":
                    depth += 1
                elif masked_code[j] == "(":
                    depth -= 1
                j -= 1
            if depth != 0:
                break
            while j >= 0 and (masked_code[j].isalnum() or masked_code[j] in "_.:"):
                j -= 1
            if j >= 0 and masked_code[j] == "@":
                i = j - 1
                continue
            break
        if masked_code[i].isalnum() or masked_code[i] == "_":
            end = i + 1
            while i >= 0 and (masked_code[i].isalnum() or masked_code[i] == "_"):
                i -= 1
            word = masked_code[i + 1 : end]
            if i >= 0 and masked_code[i] == "@":
                i -= 1
                continue
            if word in _KT_DECL_MODIFIERS:
                mods.add(word)
                continue
            break
        break
    return mods


def _check_static_async_passcode(
    kt_files: list[tuple[str, str]],
    read_errors: tuple[str, ...] | list[str] = (),
) -> CheckResult:
    check_id = "STATIC-ASYNC-PASSCODE-01"
    if read_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable Kotlin source(s) ({len(read_errors)}): {', '.join(read_errors[:5])}",
        )
    if not kt_files:
        return CheckResult(
            check_id, False, "No Kotlin files discovered under app/src/main/java/com/ombhrum/fabushi/"
        )
    verify_head_re = re.compile(
        r"\bfun\s+(?:<[^>]*>\s+)?(?:[A-Za-z0-9_?.<>]+\.)?verifyPasscode\s*\("
    )
    cb_re = re.compile(
        r"\bonVerifyPin\s*:\s*\(?\s*(suspend\s+)?\(\s*(?:[A-Za-z_]\w*\s*:\s*)?String\s*\)\s*->\s*Boolean\b"
    )
    hits: list[str] = []
    for rel, code in kt_files:
        masked = mask_kotlin_strings(code)
        for match in verify_head_re.finditer(masked):
            open_p = match.end() - 1
            close_p = _find_matching_paren(masked, open_p, lang="kotlin")
            if close_p is None:
                continue
            if not re.match(r"\s*:\s*Boolean\b", masked[close_p + 1 :]):
                continue
            mods = _preceding_kt_modifiers(masked, match.start())
            if "suspend" not in mods:
                hits.append(
                    f"{rel}:{_line_number_at(masked, match.start())} (sync fun verifyPasscode: Boolean)"
                )
        for match in cb_re.finditer(masked):
            if match.group(1) is None:
                hits.append(
                    f"{rel}:{_line_number_at(masked, match.start())} (sync onVerifyPin: (String) -> Boolean)"
                )
    if hits:
        return CheckResult(check_id, False, f"Synchronous passcode verification found: {', '.join(hits[:10])}")
    return CheckResult(
        check_id, True, f"Zero synchronous verifyPasscode / onVerifyPin signatures ({len(kt_files)} .kt files scanned)"
    )


def _check_static_slash_clean(
    kt_files: list[tuple[str, str]],
    read_errors: tuple[str, ...] | list[str] = (),
) -> CheckResult:
    check_id = "STATIC-SLASH-CLEAN-01"
    if read_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable Kotlin source(s) ({len(read_errors)}): {', '.join(read_errors[:5])}",
        )
    if not kt_files:
        return CheckResult(
            check_id, False, "No Kotlin files discovered under app/src/main/java/com/ombhrum/fabushi/"
        )
    call_head_re = re.compile(r"\bSlashCommandSuggestion\s*\(")
    stale_cmd_re = re.compile(r'"/(?:hermes|magpie|computer)"')
    hits: list[str] = []
    for rel, code in kt_files:
        masked = mask_kotlin_strings(code)
        for match in call_head_re.finditer(masked):
            open_p = match.end() - 1
            close_p = _find_matching_paren(code, open_p, lang="kotlin")
            args_str = code[open_p + 1 : close_p] if close_p is not None else code[open_p + 1 :]
            stale_m = stale_cmd_re.search(args_str)
            if stale_m is not None:
                line_no = _line_number_at(code, match.start())
                hits.append(f"{rel}:{line_no} (stale slash suggestion {stale_m.group(0)})")
    if hits:
        return CheckResult(check_id, False, f"Forbidden pattern(s): {', '.join(hits[:10])}")
    return CheckResult(
        check_id,
        True,
        f"Zero stale /hermes, /magpie, /computer slash suggestions ({len(kt_files)} .kt files scanned)",
    )


def _skip_ws(text: str, pos: int) -> int:
    n = len(text)
    while pos < n and text[pos] in " \t\r\n":
        pos += 1
    return pos


def _scan_kotlin_expr_body(code: str, start_idx: int) -> str:
    """Scan a Kotlin `= <expr>` function or property initializer starting immediately after `=`."""
    n = len(code)
    i = _skip_ws(code, start_idx)
    expr_start = i
    paren_depth = 0
    bracket_depth = 0
    paren_open_stack: list[int] = []
    last_closed_paren_open: int | None = None
    last_closed_paren_close: int | None = None
    stack: list[tuple[str, int]] = [("CODE", 0)]

    def _preceding_word_before(idx: int) -> str | None:
        k = idx - 1
        while k >= expr_start and code[k] in " \t\r\n":
            k -= 1
        if k < expr_start or not (code[k].isalnum() or code[k] == "_"):
            return None
        end = k + 1
        while k >= expr_start and (code[k].isalnum() or code[k] == "_"):
            k -= 1
        if k >= expr_start and code[k] == ".":
            return None
        return code[k + 1 : end]

    while i < n:
        mode, brace_depth = stack[-1]
        ch = code[i]
        if mode == "CODE":
            if ch == "`":
                i += 1
                while i < n and code[i] not in ("`", "\n"):
                    i += 1
                if i < n and code[i] == "`":
                    i += 1
                continue
            if code.startswith('"""', i):
                i += 3
                stack.append(("RAW_STRING", 0))
                continue
            if ch == '"':
                i += 1
                stack.append(("STRING", 0))
                continue
            if ch == "'":
                i += 1
                while i < n:
                    c = code[i]
                    i += 1
                    if c == "\\" and i < n:
                        i += 1
                    elif c in ("'", "\n"):
                        break
                continue
            if ch == "(":
                paren_open_stack.append(i)
                paren_depth += 1
                i += 1
                continue
            if ch == ")":
                if paren_depth == 0 and len(stack) == 1 and brace_depth == 0 and bracket_depth == 0:
                    break
                if paren_depth > 0:
                    paren_depth -= 1
                    opened_at = paren_open_stack.pop() if paren_open_stack else None
                    if (
                        paren_depth == 0
                        and len(stack) == 1
                        and brace_depth == 0
                        and bracket_depth == 0
                        and opened_at is not None
                    ):
                        last_closed_paren_open = opened_at
                        last_closed_paren_close = i
                i += 1
                continue
            if ch == "[":
                bracket_depth += 1
                i += 1
                continue
            if ch == "]":
                if bracket_depth > 0:
                    bracket_depth -= 1
                i += 1
                continue
            if ch == "{":
                stack[-1] = ("CODE", brace_depth + 1)
                i += 1
                continue
            if ch == "}":
                if len(stack) > 1:
                    if brace_depth == 0:
                        stack.pop()
                    else:
                        stack[-1] = ("CODE", brace_depth - 1)
                    i += 1
                    continue
                if brace_depth == 0:
                    break
                stack[-1] = ("CODE", brace_depth - 1)
                i += 1
                continue
            if ch == ";" and len(stack) == 1 and brace_depth == 0 and paren_depth == 0 and bracket_depth == 0:
                break
            if ch == "\n" and len(stack) == 1 and brace_depth == 0 and paren_depth == 0 and bracket_depth == 0:
                prev = i - 1
                while prev >= expr_start and code[prev] in " \t\r\n":
                    prev -= 1
                if prev >= expr_start and (
                    code[prev] == "."
                    or (
                        prev >= expr_start + 1
                        and code[prev - 1 : prev + 1] in {"?.", "?:", "&&", "||"}
                    )
                ):
                    i += 1
                    continue
                if (
                    prev >= expr_start
                    and prev == last_closed_paren_close
                    and last_closed_paren_open is not None
                ):
                    ctrl_kw = _preceding_word_before(last_closed_paren_open)
                    if ctrl_kw in {"if", "catch", "when"}:
                        i += 1
                        continue
                elif prev >= expr_start and (code[prev].isalnum() or code[prev] == "_"):
                    prev_word = _preceding_word_before(prev + 1)
                    if prev_word in {"else", "try", "finally", "when"}:
                        i += 1
                        continue

                j = _skip_ws(code, i + 1)
                if j < n and (
                    code[j] == "."
                    or code.startswith("?.", j)
                    or code.startswith("?:", j)
                    or code.startswith("&&", j)
                    or code.startswith("||", j)
                    or re.match(r"(?:else|catch|finally)\b", code[j:]) is not None
                ):
                    i += 1
                    continue
                break
            i += 1
        elif mode == "STRING":
            if ch == "\\" and i + 1 < n:
                i += 2
            elif ch == "$" and i + 1 < n and code[i + 1] == "{":
                i += 2
                stack.append(("CODE", 0))
            elif ch in ('"', "\n"):
                i += 1
                stack.pop()
            else:
                i += 1
        else:  # RAW_STRING
            if ch == "$" and i + 1 < n and code[i + 1] == "{":
                i += 2
                stack.append(("CODE", 0))
            elif code.startswith('"""', i):
                while i < n and code[i] == '"':
                    i += 1
                stack.pop()
            else:
                i += 1

    return code[expr_start:i].strip()


def _extract_all_fun_bodies(code: str, func_name: str) -> list[str]:
    """Return every block `{ ... }` or expression `= <expr>` body for `fun <func_name>`."""
    bodies: list[str] = []
    masked = mask_kotlin_strings(code)
    pattern = re.compile(
        rf"\bfun\s+(?:<[^>]*>\s+)?(?:[A-Za-z0-9_?.<>]+\.)?{re.escape(func_name)}\s*\("
    )
    n = len(code)
    for m in pattern.finditer(masked):
        open_paren = m.end() - 1
        close_paren = _find_matching_paren(code, open_paren, lang="kotlin")
        if close_paren is None:
            continue
        pos = _skip_ws(code, close_paren + 1)
        if pos >= n:
            continue
        if code[pos] == ":":
            pos += 1
            angle_depth = 0
            paren_depth = 0
            while pos < n:
                ch = code[pos]
                if ch == "<":
                    angle_depth += 1
                elif ch == ">" and angle_depth > 0:
                    angle_depth -= 1
                elif ch == "(":
                    paren_depth += 1
                elif ch == ")" and paren_depth > 0:
                    paren_depth -= 1
                elif angle_depth == 0 and paren_depth == 0:
                    if ch in ("{", "="):
                        break
                    if ch in ("\n", ";", "}"):
                        nxt = _skip_ws(code, pos)
                        if nxt < n and code[nxt] in ("{", "="):
                            pos = nxt
                        break
                pos += 1
        if pos >= n:
            continue
        if code[pos] == "{":
            extracted = extract_braced_block_at(code, pos, lang="kotlin")
            if extracted is not None:
                bodies.append(extracted[0])
        elif code[pos] == "=" and not code.startswith("==", pos):
            expr_body = _scan_kotlin_expr_body(code, pos + 1)
            if expr_body:
                bodies.append(expr_body)
    return bodies


def _check_static_mika_bridge(
    kt_files: list[tuple[str, str]],
    read_errors: tuple[str, ...] | list[str] = (),
) -> CheckResult:
    check_id = "STATIC-MIKA-BRIDGE-01"
    if read_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable Kotlin source(s) ({len(read_errors)}): {', '.join(read_errors[:5])}",
        )
    if not kt_files:
        return CheckResult(
            check_id, False, "No Kotlin files discovered under app/src/main/java/com/ombhrum/fabushi/"
        )

    bare_role_main_re = re.compile(r"(?<![A-Za-z0-9_])Role\.Main\b")
    model_role_main_re = re.compile(r"\bModelRole\.Main\b")
    phone_setup_sym_re = re.compile(
        r"\b(?:[A-Za-z_]\w*PhoneSetup\w*|PhoneSetup\w*|EXTRA_OPEN_PHONE_SETUP|PHONE_SETUP\w*|openPhoneSetup)\b"
    )
    phone_setup_false_re = re.compile(r"\bopenPhoneSetup\s*=\s*false\b")
    dev_settings_re = re.compile(r"\bACTION_APPLICATION_DEVELOPMENT_SETTINGS\b")
    sync_delegate_re = re.compile(r"\.\s*syncMagpieProviderKey\s*\(")
    adb_delegate_re = re.compile(r"\.\s*openWirelessAdbPairing\s*\(")

    concrete_sync_impls: list[tuple[str, str]] = []
    concrete_adb_impls: list[tuple[str, str]] = []
    for rel, code in kt_files:
        for body in _extract_all_fun_bodies(code, "syncMagpieProviderKey"):
            if not body.strip():
                continue
            masked_body = mask_kotlin_strings(body)
            is_pure_delegator = bool(
                sync_delegate_re.search(masked_body)
                and not bare_role_main_re.search(masked_body)
                and not model_role_main_re.search(masked_body)
            )
            if not is_pure_delegator:
                concrete_sync_impls.append((rel, masked_body))

        for body in _extract_all_fun_bodies(code, "openWirelessAdbPairing"):
            if not body.strip():
                continue
            masked_body = mask_kotlin_strings(body)
            is_pure_delegator = bool(
                adb_delegate_re.search(masked_body)
                and not dev_settings_re.search(masked_body)
                and not phone_setup_false_re.search(masked_body)
                and not phone_setup_sym_re.search(masked_body)
            )
            if not is_pure_delegator:
                concrete_adb_impls.append((rel, masked_body))

    problems: list[str] = []
    if not concrete_sync_impls:
        problems.append("no Kotlin file defines a concrete non-delegating fun syncMagpieProviderKey")
    else:
        for rel, masked_body in concrete_sync_impls:
            if bare_role_main_re.search(masked_body):
                problems.append(f"{rel}: syncMagpieProviderKey references invalid bare Role.Main")
            if not model_role_main_re.search(masked_body):
                problems.append(f"{rel}: syncMagpieProviderKey body does not reference ModelRole.Main")

    if not concrete_adb_impls:
        problems.append("no Kotlin file defines a concrete non-delegating fun openWirelessAdbPairing")
    else:
        for rel, masked_body in concrete_adb_impls:
            if phone_setup_false_re.search(masked_body):
                problems.append(
                    f"{rel}: openWirelessAdbPairing explicitly passes openPhoneSetup = false"
                )
                continue
            ps_match = phone_setup_sym_re.search(masked_body)
            dev_match = dev_settings_re.search(masked_body)
            if ps_match is None:
                problems.append(f"{rel}: openWirelessAdbPairing does not route to Mika PhoneSetup")
            elif dev_match is not None and dev_match.start() < ps_match.start():
                problems.append(
                    f"{rel}: openWirelessAdbPairing calls ACTION_APPLICATION_DEVELOPMENT_SETTINGS before Mika PhoneSetup"
                )

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        "syncMagpieProviderKey references ModelRole.Main and openWirelessAdbPairing routes to Mika PhoneSetup first",
    )


def _check_static_no_double_backdrop(
    kt_files: list[tuple[str, str]],
    read_errors: tuple[str, ...] | list[str] = (),
) -> CheckResult:
    check_id = "STATIC-NO-DOUBLE-BACKDROP-01"
    if read_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable Kotlin source(s) ({len(read_errors)}): {', '.join(read_errors[:5])}",
        )
    if not kt_files:
        return CheckResult(
            check_id, False, "No Kotlin files discovered under app/src/main/java/com/ombhrum/fabushi/"
        )

    def _call_lines(masked: str, name: str) -> list[int]:
        decl_re = re.compile(
            rf"\bfun\s+(?:<[^>]*>\s+)?(?:[A-Za-z0-9_?.<>]+\.)?({re.escape(name)})\s*(?:\(|\{{)"
        )
        decl_positions = {m.start(1) for m in decl_re.finditer(masked)}
        lines: list[int] = []
        for m in re.finditer(rf"\b{re.escape(name)}\s*(?:\(|\{{)", masked):
            if m.start() in decl_positions:
                continue
            lines.append(_line_number_at(masked, m.start()))
        return lines

    hits: list[str] = []
    for rel, code in kt_files:
        masked = mask_kotlin_strings(code)
        b_lines = _call_lines(masked, "OpenBotBackdropLayer")
        w_lines = _call_lines(masked, "TelegramChatWallpaperBackground")
        if b_lines and w_lines:
            hits.append(
                f"{rel} (OpenBotBackdropLayer@{b_lines[0]} + TelegramChatWallpaperBackground@{w_lines[0]})"
            )
    if hits:
        return CheckResult(check_id, False, f"Double backdrop render detected: {', '.join(hits)}")
    return CheckResult(
        check_id,
        True,
        f"Zero files call both OpenBotBackdropLayer and TelegramChatWallpaperBackground ({len(kt_files)} .kt files scanned)",
    )


def _has_custom_kotlin_getter(code: str, masked: str, after_init_idx: int) -> bool:
    """Return True if a Kotlin property initializer ending before `after_init_idx`
    is immediately followed by a custom `get()` accessor (allowing optional `;`,
    Kotlin annotations, and property-accessor modifiers without crossing `fun`/`val`/`var`).
    """
    n = len(masked)
    pos = _skip_ws(masked, after_init_idx)
    if pos < n and masked[pos] == ";":
        pos = _skip_ws(masked, pos + 1)

    annot_head_re = re.compile(
        r"@(?:[A-Za-z_][A-Za-z0-9_]*\s*:\s*)?"
        r"(?:\[|[A-Za-z_][A-Za-z0-9_]*(?:\s*\.\s*[A-Za-z_][A-Za-z0-9_]*)*)"
    )
    mod_re = re.compile(
        r"(?:public|private|internal|protected|inline|external|override|final)\b"
    )
    getter_re = re.compile(r"get\s*\(\s*\)")

    while pos < n:
        pos = _skip_ws(masked, pos)
        if pos >= n:
            return False
        if masked[pos] == "@":
            am = annot_head_re.match(masked, pos)
            if am is None:
                break
            if masked[am.end() - 1] == "[":
                depth = 1
                k = am.end()
                while k < n and depth > 0:
                    if masked[k] == "[":
                        depth += 1
                    elif masked[k] == "]":
                        depth -= 1
                    k += 1
                if depth != 0:
                    break
                pos = k
                continue
            pos = am.end()
            ws_pos = _skip_ws(masked, pos)
            if ws_pos < n and masked[ws_pos] == "<":
                depth = 1
                k = ws_pos + 1
                while k < n and depth > 0:
                    if masked[k] == "<":
                        depth += 1
                    elif masked[k] == ">":
                        depth -= 1
                    k += 1
                if depth == 0:
                    pos = k
            ws_pos = _skip_ws(masked, pos)
            if ws_pos < n and masked[ws_pos] == "(":
                close_a = _find_matching_paren(code, ws_pos, lang="kotlin")
                if close_a is None:
                    break
                pos = close_a + 1
            continue

        mm = mod_re.match(masked, pos)
        if mm is not None:
            nxt = mm.end()
            if nxt < n and masked[nxt] in " \t\r\n@":
                pos = nxt
                continue
        break

    pos = _skip_ws(masked, pos)
    return getter_re.match(masked, pos) is not None


def _check_static_minimcp_contract(repo_root: Path) -> CheckResult:
    check_id = "STATIC-MINIMCP-CONTRACT-01"
    surface_kt = (
        repo_root
        / "mobile"
        / "android"
        / "app"
        / "src"
        / "main"
        / "java"
        / "com"
        / "ombhrum"
        / "fabushi"
        / "MiniAppWebMcpSurface.kt"
    )
    unit_test = (
        repo_root
        / "mobile"
        / "android"
        / "app"
        / "src"
        / "test"
        / "java"
        / "com"
        / "ombhrum"
        / "fabushi"
        / "MiniAppWebMcpSurfaceTest.kt"
    )
    sec_test = (
        repo_root
        / "mobile"
        / "android"
        / "app"
        / "src"
        / "test"
        / "java"
        / "com"
        / "ombhrum"
        / "fabushi"
        / "MiniAppWebMcpSecurityContractTest.kt"
    )

    problems: list[str] = []
    for path in (surface_kt, unit_test, sec_test):
        rel = path.relative_to(repo_root).as_posix()
        try:
            if not path.is_file():
                problems.append(f"missing {rel}")
        except OSError as exc:
            problems.append(f"unreadable {rel}: {exc}")

    surface_raw, surface_err = _safe_read_text(surface_kt, label="MiniAppWebMcpSurface.kt")
    if surface_err is not None:
        if not any("MiniAppWebMcpSurface.kt" in p for p in problems):
            problems.append(surface_err)
    elif surface_raw is not None:
        code = strip_kotlin_comments(surface_raw)
        masked = mask_kotlin_strings(code)
        if '"fabushi.miniapp.tools.v1"' not in code:
            problems.append('MiniAppWebMcpSurface.kt missing "fabushi.miniapp.tools.v1"')
        if '"offline.capabilities"' not in code:
            problems.append('MiniAppWebMcpSurface.kt missing "offline.capabilities"')

        cap_decls = list(re.finditer(r"\b(val|var)\s+CAPABILITY_PREFIXES\b", masked))
        if not cap_decls:
            problems.append("MiniAppWebMcpSurface.kt missing val/var CAPABILITY_PREFIXES declaration")
        else:
            init_re = re.compile(r"(?:\s*:\s*[^=\n]+)?\s*(=)\s*setOf\s*(?:<[^>]*>\s*)?\(")
            for decl_m in cap_decls:
                line_no = _line_number_at(code, decl_m.start())
                if decl_m.group(1) == "var":
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} CAPABILITY_PREFIXES must be immutable 'val', not mutable 'var'"
                    )
                init_m = init_re.match(masked, decl_m.end())
                if not init_m:
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} CAPABILITY_PREFIXES must use direct setOf(...) initializer"
                    )
                    continue
                eq_pos = init_m.start(1)
                open_p = init_m.end() - 1
                close_p = _find_matching_paren(code, open_p, lang="kotlin")
                if close_p is None:
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} unclosed CAPABILITY_PREFIXES setOf(...)"
                    )
                    continue

                expr_start = _skip_ws(code, eq_pos + 1)
                expected_prefix = code[expr_start : close_p + 1]
                full_expr = _scan_kotlin_expr_body(code, eq_pos + 1)
                if not full_expr.startswith(expected_prefix):
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} malformed CAPABILITY_PREFIXES initializer expression"
                    )
                    continue
                trailing_clean = full_expr[len(expected_prefix) :].strip()
                if trailing_clean.endswith(";"):
                    trailing_clean = trailing_clean[:-1].strip()
                if trailing_clean:
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} CAPABILITY_PREFIXES has forbidden trailing expression: {trailing_clean!r}"
                    )
                if _has_custom_kotlin_getter(code, masked, close_p + 1):
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} CAPABILITY_PREFIXES must not define a custom get() accessor"
                    )

                cap_inner = code[open_p + 1 : close_p]
                raw_literals = re.findall(r'"([^"]*)"', cap_inner)
                remainder = re.sub(r'"[^"]*"', "", cap_inner)
                remainder = re.sub(r"[\s,]+", "", remainder)
                if remainder:
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} CAPABILITY_PREFIXES contains unexpected non-literal token(s): {remainder!r}"
                    )
                found_prefixes = frozenset(raw_literals)
                if found_prefixes != _CANONICAL_CAPABILITY_PREFIXES:
                    missing = sorted(_CANONICAL_CAPABILITY_PREFIXES - found_prefixes)
                    extra = sorted(found_prefixes - _CANONICAL_CAPABILITY_PREFIXES)
                    problems.append(
                        f"MiniAppWebMcpSurface.kt:{line_no} CAPABILITY_PREFIXES drift (missing={missing}, extra={extra})"
                    )

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        "MiniAppWebMcpSurface & contract tests intact (fabushi.miniapp.tools.v1, offline.capabilities, 11 canonical prefixes)",
    )


def _check_static_v270_canonical_api(repo_root: Path) -> CheckResult:
    check_id = "STATIC-V270-CANONICAL-API-01"
    rust_src_dir = repo_root / "mobile" / "android" / "rust" / "mahayana_android_host" / "src"
    if not rust_src_dir.is_dir():
        return CheckResult(
            check_id, False, "missing mobile/android/rust/mahayana_android_host/src directory"
        )
    rs_paths = sorted(rust_src_dir.rglob("*.rs"))
    if not rs_paths:
        return CheckResult(check_id, False, "no .rs files found under mahayana_android_host/src")

    combined_parts: list[str] = []
    files_by_name: dict[str, str] = {}
    for rs_path in rs_paths:
        rel = rs_path.relative_to(repo_root).as_posix()
        raw, err = _safe_read_text(rs_path, label=rel)
        if err is not None or raw is None:
            return CheckResult(check_id, False, err or f"unreadable {rel}")
        stripped = strip_rust_comments(raw)
        combined_parts.append(stripped)
        files_by_name[rs_path.name] = stripped

    combined = "\n".join(combined_parts)
    required_routes = (
        "/api/v1/fabushi/usage",
        "/api/v1/fabushi/cron",
        "/api/v1/fabushi/approvals",
        "/api/v1/fabushi/workflows",
        "/api/v1/fabushi/apps",
        "/api/v1/e2ee/prekeys/count",
        "/api/v1/secret-chats/accept",
        "/api/v1/secret-chats/rekey",
        "/api/v1/secret-chats/destroy",
    )
    problems: list[str] = []
    missing_routes = [route for route in required_routes if route not in combined]
    if missing_routes:
        problems.append(f"missing canonical v2.7.0 Rust route(s): {', '.join(missing_routes)}")

    if "e2ee.rs" in files_by_name and "gpui-telegram-e2ee-x3dh-v1" not in files_by_name["e2ee.rs"]:
        problems.append("e2ee.rs missing preserved HKDF domain separator 'gpui-telegram-e2ee-x3dh-v1'")
    if (
        "user_vault.rs" in files_by_name
        and "gpui-telegram/auth-verifier/v2" not in files_by_name["user_vault.rs"]
    ):
        problems.append(
            "user_vault.rs missing preserved HKDF domain separator 'gpui-telegram/auth-verifier/v2'"
        )

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        f"Canonical /api/v1/fabushi/*, E2EE secret-chat lifecycle & preserved HKDF domain separators verified across {len(rs_paths)} .rs files",
    )


def _check_static_v270_webview_e2ee_mcp(
    kt_files: list[tuple[str, str]],
    read_errors: tuple[str, ...] | list[str] = (),
) -> CheckResult:
    check_id = "STATIC-V270-WEBVIEW-E2EE-MCP-01"
    if read_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable Kotlin source(s) ({len(read_errors)}): {', '.join(read_errors[:5])}",
        )
    if not kt_files:
        return CheckResult(
            check_id, False, "No Kotlin files discovered under app/src/main/java/com/ombhrum/fabushi/"
        )

    all_kt = "\n".join(code for _, code in kt_files)
    problems: list[str] = []
    if "Telegram.WebView.receiveEvent" not in all_kt:
        problems.append("missing MiniApp SDK Telegram.WebView.receiveEvent bridge wiring")
    if "e2ee_plaintext_forbidden" not in all_kt.lower():
        problems.append("missing fail-closed E2EE_PLAINTEXT_FORBIDDEN cleartext lockdown guard")
    if "allowedConnectorIds" not in all_kt:
        problems.append("missing Remote MCP allowedConnectorIds connector allowlist contract")

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        f"Telegram.WebView.receiveEvent, E2EE cleartext lockdown & Remote MCP allowedConnectorIds verified ({len(kt_files)} .kt files scanned)",
    )


def _check_static_v270_no_deprecations(
    kt_files: list[tuple[str, str]],
    read_errors: tuple[str, ...] | list[str] = (),
) -> CheckResult:
    check_id = "STATIC-V270-NO-DEPRECATIONS-01"
    if read_errors:
        return CheckResult(
            check_id,
            False,
            f"Unreadable Kotlin source(s) ({len(read_errors)}): {', '.join(read_errors[:5])}",
        )
    if not kt_files:
        return CheckResult(
            check_id, False, "No Kotlin files discovered under app/src/main/java/com/ombhrum/fabushi/"
        )
    patterns = (
        ("deprecated ClickableText", re.compile(r"\bClickableText\s*\(")),
        ("deprecated quadraticBezierTo", re.compile(r"\.\s*quadraticBezierTo\s*\(")),
    )
    hits: list[str] = []
    for rel, code in kt_files:
        masked = mask_kotlin_strings(code)
        for label, pat in patterns:
            for match in pat.finditer(masked):
                line_no = _line_number_at(masked, match.start())
                hits.append(f"{rel}:{line_no} ({label})")
    if hits:
        return CheckResult(check_id, False, f"Deprecated Compose/Path API(s) found: {', '.join(hits[:10])}")
    return CheckResult(
        check_id,
        True,
        f"Zero deprecated ClickableText or Path.quadraticBezierTo calls ({len(kt_files)} .kt files scanned)",
    )


def _check_static_v270_apk_parity_guard(repo_root: Path) -> CheckResult:
    check_id = "STATIC-V270-APK-PARITY-GUARD-01"
    packager_py = repo_root / "scripts" / "package_android_release.py"
    raw, err = _safe_read_text(packager_py, label="scripts/package_android_release.py")
    if err is not None or raw is None:
        return CheckResult(check_id, False, err or "missing scripts/package_android_release.py")
    try:
        tree = ast.parse(raw)
    except (SyntaxError, ValueError, RecursionError, OSError) as exc:
        return CheckResult(check_id, False, f"package_android_release.py parse error: {exc}")

    defined_funcs = {
        node.name for node in tree.body if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef))
    }
    problems: list[str] = []
    for req_fn in ("parse_apk_manifest_version_axml", "verify_apk_version_parity"):
        if req_fn not in defined_funcs:
            problems.append(f"package_android_release.py missing def {req_fn}()")

    called_in_main = False
    for node in tree.body:
        if isinstance(node, ast.FunctionDef) and node.name == "main":
            for child in ast.walk(node):
                if (
                    isinstance(child, ast.Call)
                    and isinstance(child.func, ast.Name)
                    and child.func.id == "verify_apk_version_parity"
                ):
                    called_in_main = True
                    break
    if not called_in_main:
        problems.append("package_android_release.py main() does not invoke verify_apk_version_parity()")

    if problems:
        return CheckResult(check_id, False, "; ".join(problems))
    return CheckResult(
        check_id,
        True,
        "package_android_release.py enforces fail-closed binary AXML/aapt2 APK version parity guard",
    )


def run_static_checks(repo_root: Path) -> list[CheckResult]:
    """Execute all 23 fail-closed static checks against `repo_root`."""
    kt_files, kt_read_errors = _collect_stripped_kotlin_files(repo_root)
    return [
        _check_static_hygiene(repo_root),
        _check_static_gitignore(repo_root),
        _check_static_cargo_profile(repo_root),
        _check_static_manifest(repo_root),
        _check_static_packaging_flags(repo_root),
        _check_static_mika_elf(repo_root),
        _check_static_mika_rootfs(repo_root),
        _check_static_version(repo_root),
        _check_static_parity(repo_root),
        _check_static_updater(repo_root),
        _scan_kotlin_forbidden(
            "STATIC-NOFAKE-COMPACT-01",
            kt_files,
            (
                ("delay(450L)", re.compile(r"\bdelay\s*\(\s*450L?\s*\)")),
                ("usedTokens * 0.24", re.compile(r"\busedTokens\s*\*\s*0\.24[fFdD]?\b")),
            ),
            "Zero fake context compaction sleep/0.24 patterns",
            read_errors=kt_read_errors,
        ),
        _scan_kotlin_forbidden(
            "STATIC-NOFAKE-TRACE-01",
            kt_files,
            (
                ("fun buildDerivedTraceForMessage", re.compile(r"\bfun\s+buildDerivedTraceForMessage\b")),
                (
                    "450 + tokens * 8",
                    re.compile(r"\b450L?\s*\+\s*\(?\s*[A-Za-z0-9_.]+\s*\*\s*8L?\s*\)?"),
                ),
                (
                    "900 + idx * 350",
                    re.compile(r"\b900L?\s*\+\s*\(?\s*[A-Za-z0-9_.]+\s*\*\s*350L?\s*\)?"),
                ),
            ),
            "Zero fabricated derived TurnTrace formulas",
            read_errors=kt_read_errors,
        ),
        _scan_kotlin_forbidden(
            "STATIC-NOFAKE-VIDEONOTE-01",
            kt_files,
            (
                ("fake round video text", re.compile(r'"⭕\s*圆形视频消息')),
                (
                    "0-byte mediaSizeBytes fallback",
                    re.compile(
                        r"\bmediaSizeBytes\s*=\s*recordedBytes\?\.size(?:\?\.toLong\(\))?\s*\?:\s*0L?\b"
                    ),
                ),
            ),
            "Zero 0-byte fake round video note patterns",
            read_errors=kt_read_errors,
        ),
        _check_static_async_passcode(kt_files, read_errors=kt_read_errors),
        _check_static_slash_clean(kt_files, read_errors=kt_read_errors),
        _check_static_mika_bridge(kt_files, read_errors=kt_read_errors),
        _check_static_no_double_backdrop(kt_files, read_errors=kt_read_errors),
        _scan_kotlin_forbidden(
            "STATIC-INCHAT-SEARCH-01",
            kt_files,
            (
                (
                    "destructive in-chat search filter",
                    re.compile(r"\bval\s+searchOk\s*=\s*!state\.inChatSearchActive\b"),
                ),
            ),
            "Zero destructive in-chat search timeline filter patterns",
            read_errors=kt_read_errors,
        ),
        _check_static_minimcp_contract(repo_root),
        _check_static_v270_canonical_api(repo_root),
        _check_static_v270_webview_e2ee_mcp(kt_files, read_errors=kt_read_errors),
        _check_static_v270_no_deprecations(kt_files, read_errors=kt_read_errors),
        _check_static_v270_apk_parity_guard(repo_root),
    ]


# ---------------------------------------------------------------------------
# Binary APK Release Bundle Verification (--mode=apk)
# ---------------------------------------------------------------------------


def _reject_duplicate_json_keys(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    obj: dict[str, Any] = {}
    for key, val in pairs:
        if key in obj:
            raise ValueError(f"duplicate JSON key: {key!r}")
        obj[key] = val
    return obj


def _reject_json_constant(token: str) -> Any:
    raise ValueError(f"non-standard JSON constant forbidden: {token!r}")


def _check_contained_regular_file(
    path: Path, resolved_dir: Path, label: str
) -> tuple[Path | None, str | None]:
    """Fail closed if `path` is a symlink, missing, unresolvable (incl. ELOOP), escapes `resolved_dir`, or is not a file."""
    try:
        if path.is_symlink():
            return None, f"{label}: symlink is forbidden in release bundle"
    except OSError as exc:
        return None, f"{label}: cannot inspect file metadata ({exc})"
    try:
        resolved = path.resolve(strict=True)
    except (OSError, RuntimeError) as exc:
        return None, f"{label}: missing or unresolvable ({exc})"
    if resolved.parent != resolved_dir:
        return None, f"{label}: escapes apk-dir ({resolved})"
    try:
        if not resolved.is_file():
            return None, f"{label}: not a regular file"
    except OSError as exc:
        return None, f"{label}: cannot verify regular file ({exc})"
    return resolved, None


def _parse_lfh_extra_field(
    extra: bytes,
) -> tuple[bool, tuple[int, int] | None, str | None]:
    """Parse ZIP Local File Header TLV extra-field bytes fail-closed.

    Returns `(z64_present, z64_sizes, error)` where `z64_sizes` is `(z64_uncomp, z64_comp)`
    when a single valid `0x0001` ZIP64 record is present. Preserves valid Android `zipalign`
    `0xD935` records and `1..3` trailing zero alignment bytes; rejects TLV overflows,
    non-zero trailing fragments, duplicate `0x0001` records, and `0x0001` records with
    `data_size not in (16, 24, 28)` per PKWARE APPNOTE.TXT section 4.5.3.
    """
    pos = 0
    n = len(extra)
    z64_count = 0
    z64_sizes: tuple[int, int] | None = None

    while pos < n:
        rem = n - pos
        if rem < 4:
            if extra[pos:] == b"\x00" * rem:
                break
            return (
                z64_count > 0,
                z64_sizes,
                f"malformed trailing LFH extra bytes ({rem} non-zero byte(s))",
            )
        header_id, data_size = struct.unpack_from("<HH", extra, pos)
        pos += 4
        if pos + data_size > n:
            return (
                z64_count > 0,
                z64_sizes,
                f"malformed LFH TLV extra record 0x{header_id:04x} "
                f"(data_size={data_size} overflows {n - pos} remaining bytes)",
            )
        if header_id == 0x0001:
            z64_count += 1
            if z64_count > 1:
                return (
                    True,
                    z64_sizes,
                    f"duplicate LFH ZIP64 extra fields ({z64_count})",
                )
            if data_size not in (16, 24, 28):
                return (
                    True,
                    None,
                    f"invalid LFH ZIP64 extra field data_size={data_size} (expected 16, 24, or 28)",
                )
            z64_uncomp, z64_comp = struct.unpack_from("<QQ", extra, pos)
            z64_sizes = (z64_uncomp, z64_comp)
        pos += data_size

    return (z64_count == 1, z64_sizes, None)


@dataclasses.dataclass(frozen=True)
class _RawCdhRecord:
    flags: int
    compress_type: int
    crc: int
    comp_size: int
    uncomp_size: int
    disk_start: int
    rel_offset: int
    raw_fname: bytes
    decoded_fname: str
    extra: bytes
    comment: bytes
    concat: int = 0


@dataclasses.dataclass(frozen=True)
class _CanonicalCentralDirectory:
    eocd_pos: int
    cd_offset: int
    cd_size: int
    cd_end_limit: int
    expected_entries: int
    comment: bytes
    is_zip64: bool
    records: tuple[_RawCdhRecord, ...]


def _find_diverging_cdh_unicode_path(
    cdh_extra: bytes, raw_fname: bytes, decoded_fname: str
) -> str | None:
    """Return the first Info-ZIP 0x7075 Unicode Path that is empty, invalid UTF-8, or diverges from `decoded_fname`."""
    fname_crc = zlib.crc32(raw_fname) & 0xFFFFFFFF
    pos = 0
    n = len(cdh_extra)
    while pos + 4 <= n:
        hid, dsz = struct.unpack_from("<HH", cdh_extra, pos)
        pos += 4
        if pos + dsz > n:
            return None
        if hid == 0x7075 and dsz >= 5:
            up_ver, up_crc = struct.unpack_from("<BI", cdh_extra, pos)
            if up_ver == 1 and up_crc == fname_crc:
                try:
                    up_name = cdh_extra[pos + 5 : pos + dsz].decode("utf-8")
                except UnicodeDecodeError:
                    return "<invalid-utf8>"
                if up_name == "" or up_name != decoded_fname:
                    return up_name
        pos += dsz
    return None


def _read_canonical_central_directory(
    fp: Any,
    apk_file_size: int,
) -> tuple[_CanonicalCentralDirectory | None, str | None]:
    """Locate canonical ZIP/ZIP64 EOCD strictly from EOF, enforce `concat == 0`,
    reject `PK\\x05\\x06` in EOCD comment, and parse every raw 46-byte Central Directory Header.
    """
    if apk_file_size < 22:
        return None, f"APK too small ({apk_file_size} bytes) for ZIP EOCD"

    tail_start = max(0, apk_file_size - (65535 + 22))
    fp.seek(tail_start)
    tail = fp.read(apk_file_size - tail_start)

    eocd_pos: int | None = None
    eocd_comment_len = 0
    search_end = len(tail)
    while True:
        idx = tail.rfind(_ZIP_EOCD_MAGIC, 0, search_end)
        if idx == -1:
            break
        if idx + 22 <= len(tail):
            (comment_len,) = struct.unpack_from("<H", tail, idx + 20)
            if tail_start + idx + 22 + comment_len == apk_file_size:
                eocd_pos = tail_start + idx
                eocd_comment_len = comment_len
                break
        search_end = idx

    if eocd_pos is None:
        return None, "unable to locate canonical ZIP End of Central Directory (EOCD)"

    eocd_local = eocd_pos - tail_start
    (
        _,
        eocd_disk_no,
        eocd_cd_disk,
        eocd_entries_disk,
        eocd_entries_total,
        eocd_cd_size,
        eocd_cd_offset,
        _,
    ) = struct.unpack_from("<4sHHHHIIH", tail, eocd_local)
    eocd_comment = tail[eocd_local + 22 : eocd_local + 22 + eocd_comment_len]

    if _ZIP_EOCD_MAGIC in eocd_comment:
        return (
            None,
            "EOCD comment contains forbidden PK\\x05\\x06 signature (Dual-EOCD / apksigner violation)",
        )

    has_eocd_sentinel = (
        eocd_disk_no == 0xFFFF
        or eocd_cd_disk == 0xFFFF
        or eocd_entries_disk == 0xFFFF
        or eocd_entries_total == 0xFFFF
        or eocd_cd_size == 0xFFFFFFFF
        or eocd_cd_offset == 0xFFFFFFFF
    )

    loc_pos = eocd_pos - 20
    has_z64_locator = False
    loc_bytes = b""
    if loc_pos >= 0:
        fp.seek(loc_pos)
        loc_bytes = fp.read(20)
        has_z64_locator = len(loc_bytes) == 20 and loc_bytes[:4] == _ZIP_Z64_LOCATOR_MAGIC

    if has_z64_locator or has_eocd_sentinel:
        if not has_z64_locator:
            return None, "EOCD uses ZIP64 sentinel without valid ZIP64 EOCD Locator (PK\\x06\\x07)"
        _, z64_disk, z64_rel_off, z64_total_disks = struct.unpack("<4sIQI", loc_bytes)
        if z64_disk != 0 or z64_total_disks != 1:
            return (
                None,
                f"invalid ZIP64 EOCD Locator disk fields (disk={z64_disk}, total_disks={z64_total_disks}; expected 0 and 1)",
            )
        if z64_rel_off < 0 or z64_rel_off + 56 > loc_pos:
            return (
                None,
                f"corrupt or shifted ZIP64 EOCD offset {z64_rel_off} (locator at {loc_pos}; non-zero concat forbidden)",
            )
        fp.seek(z64_rel_off)
        z64_bytes = fp.read(56)
        if len(z64_bytes) != 56 or z64_bytes[:4] != _ZIP_Z64_EOCD_MAGIC:
            return (
                None,
                f"corrupt or shifted ZIP64 End of Central Directory record at offset {z64_rel_off} "
                f"(non-zero concat forbidden)",
            )
        (
            _,
            z64_rec_sz,
            _,
            _,
            z64_disk_no,
            z64_cd_disk,
            z64_entries_disk,
            z64_entries_total,
            z64_cd_size,
            z64_cd_offset,
        ) = struct.unpack("<4sQHHIIQQQQ", z64_bytes)
        if z64_rec_sz < 44:
            return None, f"invalid ZIP64 EOCD record size {z64_rec_sz} (< 44)"
        if z64_rel_off + 12 + z64_rec_sz != loc_pos:
            return (
                None,
                f"ZIP64 EOCD end ({z64_rel_off + 12 + z64_rec_sz}) != ZIP64 Locator offset ({loc_pos})",
            )
        if z64_disk_no != 0 or z64_cd_disk != 0:
            return (
                None,
                f"unsupported multi-disk ZIP64 EOCD (disk={z64_disk_no}, cd_disk={z64_cd_disk})",
            )
        if z64_entries_disk != z64_entries_total:
            return (
                None,
                f"ZIP64 EOCD entry count mismatch (disk={z64_entries_disk} != total={z64_entries_total})",
            )
        if eocd_disk_no not in (0, 0xFFFF) or eocd_cd_disk not in (0, 0xFFFF):
            return (
                None,
                f"standard EOCD multi-disk fields invalid in ZIP64 archive (disk={eocd_disk_no}, cd_disk={eocd_cd_disk})",
            )
        if eocd_entries_disk != 0xFFFF and eocd_entries_disk != z64_entries_disk:
            return (
                None,
                f"standard EOCD entries_disk={eocd_entries_disk} != ZIP64 {z64_entries_disk}",
            )
        if eocd_entries_total != 0xFFFF and eocd_entries_total != z64_entries_total:
            return (
                None,
                f"standard EOCD entries_total={eocd_entries_total} != ZIP64 {z64_entries_total}",
            )
        if eocd_cd_size != 0xFFFFFFFF and eocd_cd_size != z64_cd_size:
            return (
                None,
                f"standard EOCD cd_size={eocd_cd_size} != ZIP64 {z64_cd_size}",
            )
        if eocd_cd_offset != 0xFFFFFFFF and eocd_cd_offset != z64_cd_offset:
            return (
                None,
                f"standard EOCD cd_offset={eocd_cd_offset} != ZIP64 {z64_cd_offset}",
            )

        cd_end_limit = z64_rel_off
        cd_size = z64_cd_size
        cd_offset = z64_cd_offset
        expected_entries = z64_entries_total
        is_zip64 = True
    else:
        if eocd_disk_no != 0 or eocd_cd_disk != 0:
            return (
                None,
                f"unsupported multi-disk ZIP EOCD (disk={eocd_disk_no}, cd_disk={eocd_cd_disk})",
            )
        if eocd_entries_disk != eocd_entries_total:
            return (
                None,
                f"ZIP EOCD entry count mismatch (disk={eocd_entries_disk} != total={eocd_entries_total})",
            )
        cd_end_limit = eocd_pos
        cd_size = eocd_cd_size
        cd_offset = eocd_cd_offset
        expected_entries = eocd_entries_total
        is_zip64 = False

    concat = (cd_end_limit - cd_size) - cd_offset
    if cd_offset < 0 or cd_size < 0 or cd_offset + cd_size != cd_end_limit:
        return (
            None,
            f"non-zero ZIP concat / Central Directory gap forbidden for Android APK "
            f"(cd_offset={cd_offset}, cd_size={cd_size}, cd_end_limit={cd_end_limit}, concat={concat})",
        )

    records: list[_RawCdhRecord] = []
    pos = cd_offset
    cd_end = cd_offset + cd_size
    rec_idx = 0
    if cd_size > 0:
        fp.seek(cd_offset)
    while pos < cd_end:
        if pos + 46 > cd_end:
            return None, f"truncated Central Directory header at offset {pos}"
        hdr = fp.read(46)
        if len(hdr) != 46:
            return None, f"short read of Central Directory header at offset {pos}"
        (
            cdh_sig,
            _,
            _,
            cdh_flags,
            cdh_method,
            _,
            _,
            cdh_crc,
            cdh_comp,
            cdh_uncomp,
            fname_len,
            extra_len,
            comment_len,
            cdh_disk_start,
            _,
            _,
            cdh_rel_off,
        ) = struct.unpack_from("<4sHHHHHHIIIHHHHHII", hdr, 0)
        if cdh_sig != _ZIP_CDH_MAGIC:
            return None, f"invalid Central Directory signature {cdh_sig!r} at offset {pos}"
        next_pos = pos + 46 + fname_len + extra_len + comment_len
        if next_pos > cd_end:
            return None, f"Central Directory record#{rec_idx} overflows Central Directory bounds"

        raw_fname = fp.read(fname_len)
        raw_extra = fp.read(extra_len)
        raw_comment = fp.read(comment_len)
        if (
            len(raw_fname) != fname_len
            or len(raw_extra) != extra_len
            or len(raw_comment) != comment_len
        ):
            return None, f"truncated Central Directory variable fields at record#{rec_idx}"

        try:
            decoded_fname = (
                raw_fname.decode("utf-8")
                if (cdh_flags & 0x0800)
                else raw_fname.decode("cp437")
            )
        except UnicodeDecodeError as exc:
            return None, f"invalid UTF-8 filename in Central Directory record#{rec_idx}: {exc}"

        records.append(
            _RawCdhRecord(
                flags=cdh_flags,
                compress_type=cdh_method,
                crc=cdh_crc,
                comp_size=cdh_comp,
                uncomp_size=cdh_uncomp,
                disk_start=cdh_disk_start,
                rel_offset=cdh_rel_off,
                raw_fname=raw_fname,
                decoded_fname=decoded_fname,
                extra=raw_extra,
                comment=raw_comment,
                concat=0,
            )
        )
        pos = next_pos
        rec_idx += 1

    if pos != cd_end:
        return None, f"Central Directory misaligned end ({pos} != {cd_end})"
    if len(records) != expected_entries:
        return (
            None,
            f"Central Directory record count {len(records)} != EOCD total entries {expected_entries}",
        )

    return (
        _CanonicalCentralDirectory(
            eocd_pos=eocd_pos,
            cd_offset=cd_offset,
            cd_size=cd_size,
            cd_end_limit=cd_end_limit,
            expected_entries=expected_entries,
            comment=eocd_comment,
            is_zip64=is_zip64,
            records=tuple(records),
        ),
        None,
    )


def _read_raw_cdh_for_entry(
    fp: Any,
    apk_file_size: int,
    target_info: zipfile.ZipInfo,
    *,
    target_index: int | None = None,
) -> tuple[_RawCdhRecord | None, str | None]:
    """Locate and read the raw 46-byte Central Directory Header (`PK\\x01\\x02`) for `target_info`
    via strict canonical EOCD (`concat == 0`, zero `PK\\x05\\x06` in EOCD comment, ZIP64 extensible).
    """
    canonical, cd_err = _read_canonical_central_directory(fp, apk_file_size)
    if cd_err is not None or canonical is None:
        return None, cd_err or "unable to parse canonical Central Directory"

    def _validate_match(rec_idx: int, rec: _RawCdhRecord) -> str | None:
        if "\x00" in rec.decoded_fname:
            return (
                f"raw Central Directory record#{rec_idx} contains forbidden NUL byte "
                f"in filename {rec.decoded_fname!r}"
            )
        if rec.decoded_fname != target_info.filename:
            return (
                f"raw Central Directory record#{rec_idx} filename {rec.decoded_fname!r} "
                f"differs from parsed ZipInfo {target_info.filename!r}"
            )
        div_up = _find_diverging_cdh_unicode_path(rec.extra, rec.raw_fname, rec.decoded_fname)
        if div_up is not None:
            return (
                f"Central Directory record#{rec_idx} 0x7075 Unicode Path "
                f"{div_up!r} diverges from raw CDH filename {rec.decoded_fname!r}"
            )
        if not (
            rec.flags == target_info.flag_bits
            and rec.compress_type == target_info.compress_type
            and rec.crc == target_info.CRC
            and rec.extra == target_info.extra
        ):
            return (
                f"raw Central Directory record#{rec_idx} differs from parsed ZipInfo "
                f"for {target_info.filename!r}"
            )
        return None

    if target_index is not None:
        if target_index < 0 or target_index >= len(canonical.records):
            return (
                None,
                f"Central Directory record index {target_index} out of bounds "
                f"(total={len(canonical.records)})",
            )
        rec = canonical.records[target_index]
        match_err = _validate_match(target_index, rec)
        if match_err is not None:
            return None, match_err
        return rec, None

    for rec_idx, rec in enumerate(canonical.records):
        if (
            rec.decoded_fname == target_info.filename
            and "\x00" not in rec.decoded_fname
            and rec.flags == target_info.flag_bits
            and rec.compress_type == target_info.compress_type
            and rec.crc == target_info.CRC
            and rec.extra == target_info.extra
        ):
            div_up = _find_diverging_cdh_unicode_path(rec.extra, rec.raw_fname, rec.decoded_fname)
            if div_up is not None:
                return (
                    None,
                    f"Central Directory record#{rec_idx} 0x7075 Unicode Path "
                    f"{div_up!r} diverges from raw CDH filename {rec.decoded_fname!r}",
                )
            return rec, None

    return None, f"Central Directory record not found for {target_info.filename!r}"


def _validate_cdh_extra_field(
    cdh_extra: bytes,
    cdh_comp: int,
    cdh_uncomp: int,
    cdh_rel_off: int,
    cdh_disk_start: int,
    info: zipfile.ZipInfo,
    *,
    concat: int = 0,
) -> str | None:
    """Validate Central Directory Header extra bytes and raw 46-byte CDH ZIP64 sentinels fail-closed.

    Preserves valid Android `zipalign` `0xD935` records, `1..3` trailing zero alignment bytes,
    and legitimate ZIP64 `0x0001` records whenever raw CDH sentinels (`0xFFFFFFFF`/`0xFFFF`)
    require them (including `force_zip64=True` small entries). Rejects non-zero trailing
    fragments, TLV overflows, duplicate `0x0001` records, invalid `0x0001` `data_size` values,
    any `0x0001` on non-sentinel CDHs, missing `0x0001` on sentinel CDHs, and size/offset/disk mismatches.
    """
    if cdh_extra != info.extra:
        return "raw CDH extra bytes differ from parsed ZipInfo.extra"

    need_uncomp = cdh_uncomp == 0xFFFFFFFF
    need_comp = cdh_comp == 0xFFFFFFFF
    need_rel_off = cdh_rel_off == 0xFFFFFFFF
    need_disk = cdh_disk_start == 0xFFFF
    expected_z64_size = (
        (8 if need_uncomp else 0)
        + (8 if need_comp else 0)
        + (8 if need_rel_off else 0)
        + (4 if need_disk else 0)
    )

    pos = 0
    n = len(cdh_extra)
    z64_count = 0

    while pos < n:
        rem = n - pos
        if rem < 4:
            if cdh_extra[pos:] == b"\x00" * rem:
                break
            return f"malformed trailing CDH extra bytes ({rem} non-zero byte(s))"
        header_id, data_size = struct.unpack_from("<HH", cdh_extra, pos)
        pos += 4
        if pos + data_size > n:
            return (
                f"malformed CDH TLV extra record 0x{header_id:04x} "
                f"(data_size={data_size} overflows {n - pos} remaining bytes)"
            )
        if header_id == 0x0001:
            if expected_z64_size == 0:
                return "unexpected CDH ZIP64 extra field (0x0001) on non-sentinel CDH"
            z64_count += 1
            if z64_count > 1:
                return f"duplicate CDH ZIP64 extra fields ({z64_count})"
            if data_size not in (8, 12, 16, 20, 24, 28) or data_size < expected_z64_size:
                return (
                    f"invalid CDH ZIP64 extra field data_size={data_size} "
                    f"(expected one of 8, 12, 16, 20, 24, 28 and >= {expected_z64_size})"
                )

            z64_off = pos
            if need_uncomp:
                (z64_uncomp,) = struct.unpack_from("<Q", cdh_extra, z64_off)
                z64_off += 8
                if z64_uncomp != info.file_size:
                    return (
                        f"CDH ZIP64 uncompressed size mismatch "
                        f"(z64_uncomp={z64_uncomp} != info.file_size={info.file_size})"
                    )
            if need_comp:
                (z64_comp,) = struct.unpack_from("<Q", cdh_extra, z64_off)
                z64_off += 8
                if z64_comp != info.compress_size:
                    return (
                        f"CDH ZIP64 compressed size mismatch "
                        f"(z64_comp={z64_comp} != info.compress_size={info.compress_size})"
                    )
            if need_rel_off:
                (z64_rel_off,) = struct.unpack_from("<Q", cdh_extra, z64_off)
                z64_off += 8
                if z64_rel_off + concat != info.header_offset:
                    return (
                        f"CDH ZIP64 header_offset mismatch "
                        f"(z64_rel_off={z64_rel_off} + concat={concat} != {info.header_offset})"
                    )
            if need_disk:
                (z64_disk_start,) = struct.unpack_from("<I", cdh_extra, z64_off)
                z64_off += 4
                if z64_disk_start != 0:
                    return f"unsupported CDH ZIP64 disk_start={z64_disk_start} (expected 0)"

            if data_size > expected_z64_size:
                if data_size not in (16, 24, 28):
                    return (
                        f"invalid oversized CDH ZIP64 extra field data_size={data_size} "
                        f"(expected exact {expected_z64_size} or standard full record 16/24/28)"
                    )
                full_uncomp, full_comp = struct.unpack_from("<QQ", cdh_extra, pos)
                stored_mismatch = (
                    info.compress_type == zipfile.ZIP_STORED and full_uncomp != full_comp
                )
                if (
                    full_uncomp != info.file_size
                    or full_comp != info.compress_size
                    or stored_mismatch
                ):
                    return (
                        f"oversized CDH ZIP64 extra field sizes mismatch "
                        f"(full_uncomp={full_uncomp}, full_comp={full_comp}, "
                        f"expected_uncomp={info.file_size}, expected_comp={info.compress_size})"
                    )
                if data_size >= 24:
                    (full_rel_off,) = struct.unpack_from("<Q", cdh_extra, pos + 16)
                    if full_rel_off + concat != info.header_offset:
                        return (
                            f"oversized CDH ZIP64 extra field header_offset mismatch "
                            f"(full_rel_off={full_rel_off} + concat={concat} != {info.header_offset})"
                        )
                if data_size == 28:
                    (full_disk,) = struct.unpack_from("<I", cdh_extra, pos + 24)
                    expected_disk = 0 if need_disk else cdh_disk_start
                    if full_disk != expected_disk:
                        return (
                            f"oversized CDH ZIP64 extra field disk_start mismatch "
                            f"(full_disk={full_disk} != {expected_disk})"
                        )
        pos += data_size

    if expected_z64_size > 0 and z64_count == 0:
        return "CDH uses ZIP64 sentinel without ZIP64 extra field (0x0001)"
    if not need_uncomp and cdh_uncomp != info.file_size:
        return f"raw CDH uncompressed_size={cdh_uncomp} != info.file_size={info.file_size}"
    if not need_comp and cdh_comp != info.compress_size:
        return f"raw CDH compress_size={cdh_comp} != info.compress_size={info.compress_size}"
    if not need_rel_off and cdh_rel_off + concat != info.header_offset:
        return (
            f"raw CDH rel_offset={cdh_rel_off} + concat={concat} "
            f"!= info.header_offset={info.header_offset}"
        )
    if not need_disk and cdh_disk_start != 0:
        return f"CDH disk_start={cdh_disk_start} (expected 0 for single-disk APK)"
    return None


def _verify_single_apk(apk_path: Path, *, resolved_dir: Path | None = None) -> list[CheckResult]:
    name = apk_path.name
    archive_id = f"APK-ARCHIVE-{name}"
    elf_id = f"APK-ELF16K-{name}"
    rootfs_id = f"APK-ROOTFS-{name}"

    def _fail_all(msg: str) -> list[CheckResult]:
        return [
            CheckResult(archive_id, False, msg),
            CheckResult(elf_id, False, msg),
            CheckResult(rootfs_id, False, msg),
        ]

    if resolved_dir is not None:
        resolved_apk, path_err = _check_contained_regular_file(apk_path, resolved_dir, name)
        if path_err is not None or resolved_apk is None:
            return _fail_all(path_err or f"{name}: invalid APK path")
        apk_path = resolved_apk
    else:
        try:
            if apk_path.is_symlink():
                return _fail_all(f"{name}: symlink is forbidden in release bundle")
        except OSError as exc:
            return _fail_all(f"{name}: cannot inspect APK ({exc})")

    zip_errors = (
        zipfile.BadZipFile,
        zlib.error,
        lzma.LZMAError,
        OSError,
        RuntimeError,
        EOFError,
        struct.error,
        ValueError,
    )

    with warnings.catch_warnings(record=True) as caught_warnings:
        warnings.simplefilter("always")
        try:
            zf = zipfile.ZipFile(apk_path, "r")
        except zip_errors as exc:
            return _fail_all(f"{name}: invalid ZIP archive ({exc})")

        open_warning_msgs = [
            f"ZIP warning ({w.category.__name__}): {w.message}" for w in caught_warnings
        ]
        warn_cursor = len(caught_warnings)

        with zf:
            # 0. Canonical EOCD, strict concat == 0, zipfile parity (public attrs only), & full raw CD audit
            try:
                with apk_path.open("rb") as raw_fh:
                    raw_fh.seek(0, os.SEEK_END)
                    apk_file_size = raw_fh.tell()
                    canonical_cd, cd_audit_err = _read_canonical_central_directory(
                        raw_fh, apk_file_size
                    )
            except (OSError, struct.error, ValueError) as exc:
                canonical_cd = None
                cd_audit_err = f"failed reading canonical Central Directory ({exc})"
                apk_file_size = 0

            if cd_audit_err is not None or canonical_cd is None:
                detail_parts = [f"{name}: {cd_audit_err or 'invalid canonical Central Directory'}"]
                detail_parts.extend(open_warning_msgs)
                return _fail_all("; ".join(detail_parts))

            infolist = zf.infolist()
            eocd_parity_errors: list[str] = []
            if zf.start_dir != canonical_cd.cd_offset:
                eocd_parity_errors.append(
                    f"ZipFile.start_dir={zf.start_dir} != canonical Central Directory offset "
                    f"{canonical_cd.cd_offset} (Dual-EOCD / polyglot mismatch)"
                )
            if zf.comment != canonical_cd.comment:
                eocd_parity_errors.append(
                    f"ZipFile.comment (len={len(zf.comment)}) != canonical EOCD comment "
                    f"(len={len(canonical_cd.comment)}) (Dual-EOCD mismatch)"
                )
            if len(canonical_cd.records) != len(infolist):
                eocd_parity_errors.append(
                    f"canonical Central Directory record count {len(canonical_cd.records)} "
                    f"!= ZipFile.infolist() count {len(infolist)}"
                )
            if eocd_parity_errors:
                eocd_parity_errors.extend(open_warning_msgs)
                return _fail_all(f"{name}: " + "; ".join(eocd_parity_errors))

            # Full 1-to-1 structural equivalence audit across EVERY raw CDH record vs ZipInfo
            full_cd_errors: list[str] = []
            raw_names_counts: dict[str, int] = {}
            for cdh_idx, (raw_cdh, info) in enumerate(zip(canonical_cd.records, infolist)):
                raw_names_counts[raw_cdh.decoded_fname] = (
                    raw_names_counts.get(raw_cdh.decoded_fname, 0) + 1
                )
                if raw_cdh.flags != info.flag_bits:
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): flag_bits mismatch "
                        f"(raw=0x{raw_cdh.flags:04x} != parsed=0x{info.flag_bits:04x})"
                    )
                if raw_cdh.compress_type != info.compress_type:
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): compress_type mismatch "
                        f"(raw={raw_cdh.compress_type} != parsed={info.compress_type})"
                    )
                if raw_cdh.crc != info.CRC:
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): CRC mismatch "
                        f"(raw=0x{raw_cdh.crc:08x} != parsed=0x{info.CRC:08x})"
                    )
                if raw_cdh.extra != info.extra:
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): extra bytes mismatch"
                    )
                if (
                    "\x00" in raw_cdh.decoded_fname
                    or "\x00" in info.orig_filename
                    or "\x00" in info.filename
                ):
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} contains forbidden NUL byte in filename "
                        f"(raw={raw_cdh.decoded_fname!r}, orig={info.orig_filename!r}, parsed={info.filename!r})"
                    )
                elif raw_cdh.decoded_fname != info.filename or info.orig_filename != info.filename:
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} filename divergence forbidden "
                        f"(raw={raw_cdh.decoded_fname!r}, orig={info.orig_filename!r}, parsed={info.filename!r})"
                    )

                div_up = _find_diverging_cdh_unicode_path(
                    raw_cdh.extra, raw_cdh.raw_fname, raw_cdh.decoded_fname
                )
                if div_up is not None:
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} 0x7075 Unicode Path {div_up!r} "
                        f"diverges from raw CDH filename {raw_cdh.decoded_fname!r}"
                    )

                cdh_extra_err = _validate_cdh_extra_field(
                    raw_cdh.extra,
                    raw_cdh.comp_size,
                    raw_cdh.uncomp_size,
                    raw_cdh.rel_offset,
                    raw_cdh.disk_start,
                    info,
                    concat=0,
                )
                if cdh_extra_err is not None:
                    full_cd_errors.append(
                        f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): {cdh_extra_err}"
                    )

            # Explicit pure-Python raw CDH/LFH byte-span overlap & duplicate-LFH-offset audit
            # (fail-closed across Python 3.12.3+ without relying on Python 3.12.4+ zipfile UserWarning).
            entry_spans: list[tuple[int, int, int, str]] = []
            try:
                with apk_path.open("rb") as raw_span_fh:
                    for cdh_idx, (raw_cdh, info) in enumerate(zip(canonical_cd.records, infolist)):
                        lfh_off = info.header_offset
                        if lfh_off < 0 or lfh_off + 30 > canonical_cd.cd_offset:
                            full_cd_errors.append(
                                f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): "
                                f"LFH offset {lfh_off} out of bounds (cd_offset={canonical_cd.cd_offset})"
                            )
                            continue
                        raw_span_fh.seek(lfh_off)
                        lfh_hdr = raw_span_fh.read(30)
                        if len(lfh_hdr) != 30 or lfh_hdr[:4] != _ZIP_LFH_MAGIC:
                            full_cd_errors.append(
                                f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): "
                                f"invalid LFH signature {lfh_hdr[:4]!r} at offset {lfh_off}"
                            )
                            continue
                        lfh_fname_len, lfh_extra_len = struct.unpack_from("<HH", lfh_hdr, 26)
                        min_dd_len = 12 if (raw_cdh.flags & 0x0008) else 0
                        entry_end = (
                            lfh_off + 30 + lfh_fname_len + lfh_extra_len + info.compress_size + min_dd_len
                        )
                        if entry_end > canonical_cd.cd_offset:
                            full_cd_errors.append(
                                f"CDH record#{cdh_idx} ({raw_cdh.decoded_fname}): "
                                f"entry span [{lfh_off}..{entry_end}) overlaps Central Directory at {canonical_cd.cd_offset}"
                            )
                            continue
                        entry_spans.append((lfh_off, entry_end, cdh_idx, raw_cdh.decoded_fname))
            except (OSError, struct.error, ValueError) as exc:
                full_cd_errors.append(f"failed auditing ZIP entry LFH byte spans ({exc})")

            if entry_spans:
                entry_spans.sort(key=lambda s: (s[0], s[1], s[2]))
                prev_start, prev_end, prev_idx, prev_name = entry_spans[0]
                for cur_start, cur_end, cur_idx, cur_name in entry_spans[1:]:
                    if cur_start == prev_start:
                        full_cd_errors.append(
                            f"overlapping ZIP entries: CDH record#{prev_idx} ({prev_name}) and "
                            f"record#{cur_idx} ({cur_name}) share identical LFH offset {cur_start}"
                        )
                    elif cur_start < prev_end:
                        full_cd_errors.append(
                            f"overlapping ZIP entries: CDH record#{prev_idx} ({prev_name}) span "
                            f"[{prev_start}..{prev_end}) overlaps record#{cur_idx} ({cur_name}) "
                            f"at LFH offset {cur_start}"
                        )
                    if cur_end > prev_end:
                        prev_start, prev_end, prev_idx, prev_name = (
                            cur_start,
                            cur_end,
                            cur_idx,
                            cur_name,
                        )

            # 1. Duplicate ZIP entry detection + CRC + AXML + DEX
            arch_problems: list[str] = []
            infos_by_name: dict[str, list[zipfile.ZipInfo]] = {}
            infos_by_orig_name: dict[str, list[zipfile.ZipInfo]] = {}
            for info in infolist:
                infos_by_name.setdefault(info.filename, []).append(info)
                infos_by_orig_name.setdefault(info.orig_filename, []).append(info)

            dup_names = sorted(fname for fname, lst in infos_by_name.items() if len(lst) > 1)
            if dup_names:
                arch_problems.append(
                    f"duplicate ZIP entries forbidden ({len(dup_names)}): {', '.join(dup_names[:10])}"
                )
            dup_orig_names = sorted(
                fname
                for fname, lst in infos_by_orig_name.items()
                if len(lst) > 1 and fname not in dup_names
            )
            if dup_orig_names:
                arch_problems.append(
                    f"duplicate raw CDH ZIP entries forbidden ({len(dup_orig_names)}): {', '.join(dup_orig_names[:10])}"
                )
            dup_raw_names = sorted(
                fname
                for fname, cnt in raw_names_counts.items()
                if cnt > 1 and fname not in dup_names and fname not in dup_orig_names
            )
            if dup_raw_names:
                arch_problems.append(
                    f"duplicate decoded CDH entries forbidden ({len(dup_raw_names)}): {', '.join(dup_raw_names[:10])}"
                )

            try:
                bad_entry = zf.testzip()
                if bad_entry is not None:
                    arch_problems.append(f"corrupt ZIP CRC in entry {bad_entry!r}")
            except zip_errors as exc:
                arch_problems.append(f"ZIP integrity test failed: {exc}")

            manifest_infos = infos_by_name.get("AndroidManifest.xml", [])
            if not manifest_infos:
                arch_problems.append("missing AndroidManifest.xml")
            else:
                for idx, info in enumerate(manifest_infos):
                    try:
                        axml = zf.read(info)
                        if len(axml) < 8 or axml[:4] != _AXML_MAGIC:
                            arch_problems.append(
                                f"AndroidManifest.xml#{idx} invalid binary AXML header {axml[:4]!r} (len={len(axml)})"
                            )
                    except zip_errors as exc:
                        arch_problems.append(f"AndroidManifest.xml#{idx} unreadable: {exc}")

            dex_infos = infos_by_name.get("classes.dex", [])
            if not dex_infos:
                arch_problems.append("missing classes.dex")
            else:
                for idx, info in enumerate(dex_infos):
                    try:
                        dex = zf.read(info)
                        if len(dex) < 8 or dex[:4] != _DEX_MAGIC:
                            arch_problems.append(
                                f"classes.dex#{idx} invalid DEX magic {dex[:4]!r} (len={len(dex)})"
                            )
                    except zip_errors as exc:
                        arch_problems.append(f"classes.dex#{idx} unreadable: {exc}")

            # 2. All 5 native ELF64 16KB .so binaries (inspecting every matching ZipInfo directly)
            elf_problems: list[str] = []
            elf_ok: list[str] = []
            for entry_name, machine, allowed_types in _APK_ELF_SPECS:
                so_infos = infos_by_name.get(entry_name, [])
                orig_so_infos = infos_by_orig_name.get(entry_name, [])
                if not so_infos:
                    elf_problems.append(f"missing {entry_name}")
                    continue
                entry_all_ok = True
                seen_so_ids = {id(i) for i in so_infos}
                if len(orig_so_infos) > 1:
                    elf_problems.append(
                        f"{entry_name}: duplicate raw CDH entries forbidden ({len(orig_so_infos)})"
                    )
                    entry_all_ok = False
                for other in orig_so_infos:
                    if id(other) not in seen_so_ids:
                        elf_problems.append(
                            f"{entry_name}: shadowed by raw CDH entry "
                            f"(orig={other.orig_filename!r}, parsed={other.filename!r})"
                        )
                        entry_all_ok = False
                for idx, info in enumerate(so_infos):
                    so_label = entry_name if len(so_infos) == 1 else f"{entry_name}#{idx}"
                    if (
                        "\x00" in info.orig_filename
                        or "\x00" in info.filename
                        or info.orig_filename != info.filename
                    ):
                        elf_problems.append(
                            f"{so_label}: raw CDH filename divergence/NUL forbidden "
                            f"(orig={info.orig_filename!r}, parsed={info.filename!r})"
                        )
                        entry_all_ok = False
                    try:
                        raw_so = zf.read(info)
                    except zip_errors as exc:
                        elf_problems.append(f"{so_label}: unreadable ({exc})")
                        entry_all_ok = False
                        continue
                    ok, msg = verify_elf64_16kb(
                        raw_so,
                        expected_machine=machine,
                        allowed_types=allowed_types,
                        label=so_label,
                    )
                    if not ok:
                        elf_problems.append(msg)
                        entry_all_ok = False
                if entry_all_ok:
                    elf_ok.append(entry_name)

            # 3. assets/runtime/rootfs.tar.xz strictly ZIP_STORED (both CDH and LFH) + XZ magic
            rootfs_entry = "assets/runtime/rootfs.tar.xz"
            rootfs_problems: list[str] = []
            rootfs_size = 0
            rootfs_infos = infos_by_name.get(rootfs_entry, [])
            orig_rootfs_infos = infos_by_orig_name.get(rootfs_entry, [])
            if not rootfs_infos:
                rootfs_problems.append(f"missing {rootfs_entry}")
            else:
                seen_rf_ids = {id(i) for i in rootfs_infos}
                if len(orig_rootfs_infos) > 1:
                    rootfs_problems.append(
                        f"{rootfs_entry}: duplicate raw CDH entries forbidden ({len(orig_rootfs_infos)})"
                    )
                for other in orig_rootfs_infos:
                    if id(other) not in seen_rf_ids:
                        rootfs_problems.append(
                            f"{rootfs_entry}: shadowed by raw CDH entry "
                            f"(orig={other.orig_filename!r}, parsed={other.filename!r})"
                        )
                for idx, info in enumerate(rootfs_infos):
                    rf_label = rootfs_entry if len(rootfs_infos) == 1 else f"{rootfs_entry}#{idx}"
                    rootfs_size = info.file_size
                    if (
                        "\x00" in info.orig_filename
                        or "\x00" in info.filename
                        or info.orig_filename != info.filename
                    ):
                        rootfs_problems.append(
                            f"{rf_label}: raw CDH filename divergence/NUL forbidden "
                            f"(orig={info.orig_filename!r}, parsed={info.filename!r})"
                        )
                    cdh_enc_bits = info.flag_bits & _ZIP_FORBIDDEN_ENC_MASK
                    if cdh_enc_bits != 0:
                        rootfs_problems.append(
                            f"{rf_label}: CDH forbidden encryption/masking flag bits 0x{cdh_enc_bits:04x} "
                            f"set (flag_bits=0x{info.flag_bits:04x})"
                        )
                    if info.compress_type != zipfile.ZIP_STORED:
                        rootfs_problems.append(
                            f"{rf_label}: CDH compress_type={info.compress_type} (expected ZIP_STORED=0)"
                        )
                    if info.compress_size != info.file_size:
                        rootfs_problems.append(
                            f"{rf_label}: CDH compress_size={info.compress_size} != file_size={info.file_size}"
                        )
                    # Verify full 30-byte ZIP Local File Header & streaming Data Descriptor
                    try:
                        with apk_path.open("rb") as raw_fh:
                            if info.header_offset < 0 or info.header_offset + 30 > apk_file_size:
                                rootfs_problems.append(
                                    f"{rf_label}: truncated or out-of-bounds ZIP Local File Header at offset "
                                    f"{info.header_offset} (apk_size={apk_file_size})"
                                )
                            else:
                                raw_fh.seek(info.header_offset)
                                lfh = raw_fh.read(30)
                                if len(lfh) < 30:
                                    rootfs_problems.append(
                                        f"{rf_label}: truncated ZIP Local File Header at offset {info.header_offset}"
                                    )
                                else:
                                    (
                                        lfh_sig,
                                        _,
                                        lfh_flags,
                                        lfh_compress_method,
                                        _,
                                        _,
                                        lfh_crc,
                                        lfh_comp_size,
                                        lfh_uncomp_size,
                                        lfh_fname_len,
                                        lfh_extra_len,
                                    ) = struct.unpack_from("<4sHHHHHIIIHH", lfh, 0)
                                    if lfh_sig != _ZIP_LFH_MAGIC:
                                        rootfs_problems.append(
                                            f"{rf_label}: invalid ZIP Local File Header signature {lfh_sig!r} at offset {info.header_offset}"
                                        )
                                    else:
                                        lfh_enc_bits = lfh_flags & _ZIP_FORBIDDEN_ENC_MASK
                                        if lfh_enc_bits != 0:
                                            rootfs_problems.append(
                                                f"{rf_label}: LFH forbidden encryption/masking flag bits 0x{lfh_enc_bits:04x} "
                                                f"set (lfh_flags=0x{lfh_flags:04x})"
                                            )
                                        if lfh_compress_method != zipfile.ZIP_STORED:
                                            rootfs_problems.append(
                                                f"{rf_label}: LFH compress_method={lfh_compress_method} (expected ZIP_STORED=0)"
                                            )
                                        lfh_streaming = (lfh_flags & 0x0008) != 0
                                        cdh_streaming = (info.flag_bits & 0x0008) != 0
                                        if lfh_streaming != cdh_streaming:
                                            rootfs_problems.append(
                                                f"{rf_label}: CDH/LFH streaming bit-3 mismatch "
                                                f"(cdh_flags=0x{info.flag_bits:04x}, lfh_flags=0x{lfh_flags:04x})"
                                            )
                                        lfh_data_offset = (
                                            info.header_offset + 30 + lfh_fname_len + lfh_extra_len
                                        )
                                        if lfh_fname_len <= 0 or lfh_data_offset > apk_file_size:
                                            rootfs_problems.append(
                                                f"{rf_label}: invalid LFH header bounds "
                                                f"(header_offset={info.header_offset}, fname_len={lfh_fname_len}, "
                                                f"extra_len={lfh_extra_len}, apk_size={apk_file_size})"
                                            )
                                        else:
                                            z64_present = False
                                            z64_sizes: tuple[int, int] | None = None
                                            extra_ok = True
                                            if lfh_extra_len > 0:
                                                raw_fh.seek(info.header_offset + 30 + lfh_fname_len)
                                                extra_bytes = raw_fh.read(lfh_extra_len)
                                                if len(extra_bytes) != lfh_extra_len:
                                                    extra_ok = False
                                                    rootfs_problems.append(
                                                        f"{rf_label}: truncated LFH extra field "
                                                        f"({len(extra_bytes)} != {lfh_extra_len})"
                                                    )
                                                else:
                                                    z64_present, z64_sizes, extra_err = (
                                                        _parse_lfh_extra_field(extra_bytes)
                                                    )
                                                    if extra_err is not None:
                                                        extra_ok = False
                                                        rootfs_problems.append(
                                                            f"{rf_label}: {extra_err}"
                                                        )

                                            has_sentinel = (
                                                lfh_comp_size == 0xFFFFFFFF
                                                or lfh_uncomp_size == 0xFFFFFFFF
                                            )

                                            if not lfh_streaming:
                                                if lfh_crc != info.CRC:
                                                    rootfs_problems.append(
                                                        f"{rf_label}: LFH crc32=0x{lfh_crc:08x} != CDH crc32=0x{info.CRC:08x}"
                                                    )
                                                if has_sentinel:
                                                    if (
                                                        lfh_comp_size != 0xFFFFFFFF
                                                        and lfh_comp_size != info.compress_size
                                                    ):
                                                        rootfs_problems.append(
                                                            f"{rf_label}: LFH non-sentinel compress_size={lfh_comp_size} != CDH {info.compress_size}"
                                                        )
                                                    if (
                                                        lfh_uncomp_size != 0xFFFFFFFF
                                                        and lfh_uncomp_size != info.file_size
                                                    ):
                                                        rootfs_problems.append(
                                                            f"{rf_label}: LFH non-sentinel uncompressed_size={lfh_uncomp_size} != CDH {info.file_size}"
                                                        )
                                                    if extra_ok:
                                                        if not z64_present or z64_sizes is None:
                                                            rootfs_problems.append(
                                                                f"{rf_label}: LFH uses 0xFFFFFFFF sentinel without ZIP64 extra field (0x0001)"
                                                            )
                                                        else:
                                                            z64_uncomp, z64_comp = z64_sizes
                                                            if not (
                                                                z64_comp == z64_uncomp
                                                                and z64_comp == info.compress_size
                                                                and z64_uncomp == info.file_size
                                                            ):
                                                                rootfs_problems.append(
                                                                    f"{rf_label}: LFH ZIP64 sizes mismatch "
                                                                    f"(lfh_comp={z64_comp}, lfh_uncomp={z64_uncomp}, "
                                                                    f"cdh_comp={info.compress_size}, cdh_uncomp={info.file_size})"
                                                                )
                                                else:
                                                    if z64_present:
                                                        rootfs_problems.append(
                                                            f"{rf_label}: unexpected LFH ZIP64 extra field (0x0001) on non-sentinel LFH"
                                                        )
                                                    if not (
                                                        lfh_comp_size == lfh_uncomp_size
                                                        and lfh_comp_size == info.compress_size
                                                        and lfh_uncomp_size == info.file_size
                                                    ):
                                                        rootfs_problems.append(
                                                            f"{rf_label}: LFH sizes mismatch "
                                                            f"(lfh_comp={lfh_comp_size}, lfh_uncomp={lfh_uncomp_size}, "
                                                            f"cdh_comp={info.compress_size}, cdh_uncomp={info.file_size})"
                                                        )
                                            else:
                                                all_deferred = lfh_crc == 0 and (
                                                    (
                                                        (lfh_comp_size, lfh_uncomp_size) == (0, 0)
                                                        and not z64_present
                                                    )
                                                    or (
                                                        (lfh_comp_size, lfh_uncomp_size)
                                                        == (0xFFFFFFFF, 0xFFFFFFFF)
                                                        and extra_ok
                                                        and z64_present
                                                        and z64_sizes == (0, 0)
                                                    )
                                                )
                                                if not has_sentinel:
                                                    all_populated = (
                                                        lfh_crc == info.CRC
                                                        and not z64_present
                                                        and lfh_comp_size == info.compress_size
                                                        and lfh_uncomp_size == info.file_size
                                                        and lfh_comp_size == lfh_uncomp_size
                                                    )
                                                else:
                                                    all_populated = (
                                                        lfh_crc == info.CRC
                                                        and extra_ok
                                                        and z64_present
                                                        and z64_sizes is not None
                                                        and z64_sizes
                                                        == (info.file_size, info.compress_size)
                                                        and z64_sizes[0] == z64_sizes[1]
                                                        and (
                                                            lfh_comp_size == 0xFFFFFFFF
                                                            or lfh_comp_size == info.compress_size
                                                        )
                                                        and (
                                                            lfh_uncomp_size == 0xFFFFFFFF
                                                            or lfh_uncomp_size == info.file_size
                                                        )
                                                    )
                                                if not (all_deferred or all_populated):
                                                    rootfs_problems.append(
                                                        f"{rf_label}: invalid streaming LFH header state "
                                                        f"(crc=0x{lfh_crc:08x}, comp={lfh_comp_size}, "
                                                        f"uncomp={lfh_uncomp_size}, z64_present={z64_present}, "
                                                        f"z64_sizes={z64_sizes}, cdh_crc=0x{info.CRC:08x}, "
                                                        f"cdh_comp={info.compress_size}, cdh_uncomp={info.file_size})"
                                                    )

                                                dd_off = lfh_data_offset + info.compress_size
                                                use_z64_dd = (
                                                    z64_present
                                                    or info.compress_size >= 0xFFFFFFFF
                                                    or info.file_size >= 0xFFFFFFFF
                                                )
                                                dd_payload_len = 20 if use_z64_dd else 12
                                                dd_fmt = "<IQQ" if use_z64_dd else "<III"
                                                if dd_off < 0 or dd_off + dd_payload_len > apk_file_size:
                                                    rootfs_problems.append(
                                                        f"{rf_label}: truncated streaming Data Descriptor at offset {dd_off} "
                                                        f"(need >= {dd_payload_len} bytes, apk_size={apk_file_size})"
                                                    )
                                                else:
                                                    raw_fh.seek(dd_off)
                                                    dd_raw = raw_fh.read(4 + dd_payload_len)
                                                    expected_dd = (
                                                        info.CRC,
                                                        info.compress_size,
                                                        info.file_size,
                                                    )
                                                    dd_valid = False
                                                    dd_desc = "unparsed"
                                                    if (
                                                        dd_raw.startswith(_ZIP_DD_MAGIC)
                                                        and len(dd_raw) >= 4 + dd_payload_len
                                                    ):
                                                        dd_vals = struct.unpack_from(
                                                            dd_fmt, dd_raw, 4
                                                        )
                                                        dd_desc = (
                                                            f"signed(crc=0x{dd_vals[0]:08x}, "
                                                            f"comp={dd_vals[1]}, uncomp={dd_vals[2]})"
                                                        )
                                                        if dd_vals == expected_dd:
                                                            dd_valid = True
                                                        elif (
                                                            info.CRC == 0x08074B50
                                                            and len(dd_raw) >= dd_payload_len
                                                        ):
                                                            unsigned_vals = struct.unpack_from(
                                                                dd_fmt, dd_raw, 0
                                                            )
                                                            if unsigned_vals == expected_dd:
                                                                dd_valid = True
                                                    elif len(dd_raw) >= dd_payload_len:
                                                        dd_vals = struct.unpack_from(
                                                            dd_fmt, dd_raw, 0
                                                        )
                                                        dd_desc = (
                                                            f"unsigned(crc=0x{dd_vals[0]:08x}, "
                                                            f"comp={dd_vals[1]}, uncomp={dd_vals[2]})"
                                                        )
                                                        if dd_vals == expected_dd:
                                                            dd_valid = True
                                                    if not dd_valid:
                                                        rootfs_problems.append(
                                                            f"{rf_label}: streaming Data Descriptor mismatch at offset {dd_off} "
                                                            f"(got {dd_desc}, expected crc=0x{info.CRC:08x}, "
                                                            f"comp={info.compress_size}, uncomp={info.file_size}, zip64={use_z64_dd})"
                                                        )
                    except (OSError, ValueError, struct.error) as exc:
                        rootfs_problems.append(f"{rf_label}: failed reading ZIP LFH ({exc})")

                    if info.file_size <= 0:
                        rootfs_problems.append(f"{rf_label}: empty (0 bytes)")
                    else:
                        try:
                            with zf.open(info, "r") as rfh:
                                head = rfh.read(len(_XZ_MAGIC))
                            if head != _XZ_MAGIC:
                                rootfs_problems.append(f"{rf_label}: invalid XZ magic {head!r}")
                        except zip_errors as exc:
                            rootfs_problems.append(f"{rf_label}: unreadable ({exc})")

            op_warning_msgs = [
                f"ZIP warning ({w.category.__name__}): {w.message}"
                for w in caught_warnings[warn_cursor:]
            ]
            structural_failures = [*open_warning_msgs, *op_warning_msgs, *full_cd_errors]
            if structural_failures:
                for target_list in (arch_problems, elf_problems, rootfs_problems):
                    existing = set(target_list)
                    for msg in structural_failures:
                        if msg not in existing:
                            target_list.append(msg)
                            existing.add(msg)

            archive_res = (
                CheckResult(archive_id, False, "; ".join(arch_problems))
                if arch_problems
                else CheckResult(
                    archive_id, True, f"{name}: ZIP CRC ok, zero duplicates, valid AXML & DEX headers"
                )
            )
            elf_res = (
                CheckResult(elf_id, False, "; ".join(elf_problems))
                if elf_problems
                else CheckResult(
                    elf_id, True, f"{name}: all {len(elf_ok)} native .so ELF64 16KB aligned"
                )
            )
            rootfs_res = (
                CheckResult(rootfs_id, False, "; ".join(rootfs_problems))
                if rootfs_problems
                else CheckResult(
                    rootfs_id,
                    True,
                    f"{name}: {rootfs_entry} ZIP_STORED CDH+LFH ({rootfs_size} bytes, valid XZ magic)",
                )
            )

            return [archive_res, elf_res, rootfs_res]


def run_apk_checks(
    apk_dir: Path,
    *,
    expected_tag: str | None = None,
    expected_version: str | None = None,
    expected_version_code: int | None = None,
    expected_repo: str = CANONICAL_REPOSITORY,
    allow_partial_variants: bool = False,
) -> list[CheckResult]:
    """Execute full opaque-box release bundle & APK binary checks inside `apk_dir`."""
    results: list[CheckResult] = []
    resolved_dir = apk_dir.resolve()

    # 1. fabushi-android-update.json
    manifest_id = "APK-UPDATE-MANIFEST-01"
    manifest_path = resolved_dir / "fabushi-android-update.json"
    manifest_tag: str | None = None
    manifest_problems: list[str] = []
    manifest_data: dict[str, Any] | None = None

    resolved_manifest, manifest_path_err = _check_contained_regular_file(
        manifest_path, resolved_dir, "fabushi-android-update.json"
    )
    if manifest_path_err is not None or resolved_manifest is None:
        manifest_problems.append(manifest_path_err or "missing fabushi-android-update.json")
    else:
        try:
            manifest_stat_size = resolved_manifest.stat().st_size
            if manifest_stat_size > MAX_MANIFEST_BYTES:
                manifest_problems.append(
                    f"fabushi-android-update.json size {manifest_stat_size} exceeds MAX_MANIFEST_BYTES ({MAX_MANIFEST_BYTES})"
                )
            else:
                raw_manifest_bytes = resolved_manifest.read_bytes()
                if len(raw_manifest_bytes) > MAX_MANIFEST_BYTES:
                    manifest_problems.append(
                        f"fabushi-android-update.json size {len(raw_manifest_bytes)} exceeds MAX_MANIFEST_BYTES ({MAX_MANIFEST_BYTES})"
                    )
                else:
                    manifest_text = raw_manifest_bytes.decode("utf-8")
                    loaded = json.loads(
                        manifest_text,
                        object_pairs_hook=_reject_duplicate_json_keys,
                        parse_constant=_reject_json_constant,
                    )
                    if not isinstance(loaded, dict):
                        manifest_problems.append("fabushi-android-update.json root must be JSON object")
                    else:
                        manifest_data = loaded
        except (ValueError, UnicodeDecodeError, OSError, RecursionError) as exc:
            manifest_problems.append(f"invalid or unreadable fabushi-android-update.json: {exc}")

    if manifest_data is not None:
        missing_keys = sorted(_REQUIRED_UPDATE_MANIFEST_KEYS - set(manifest_data.keys()))
        extra_keys = sorted(set(manifest_data.keys()) - _REQUIRED_UPDATE_MANIFEST_KEYS)
        if missing_keys:
            manifest_problems.append(f"missing required keys: {', '.join(missing_keys)}")
        if extra_keys:
            manifest_problems.append(f"unexpected extra keys: {', '.join(extra_keys)}")
        if not missing_keys:
            schema_ver = manifest_data["schemaVersion"]
            if isinstance(schema_ver, bool) or not isinstance(schema_ver, int) or schema_ver != 1:
                manifest_problems.append(f"schemaVersion={schema_ver!r} (expected int 1)")

            repo_val = manifest_data["repository"]
            try:
                validate_repository_slug(repo_val)
                if repo_val != expected_repo:
                    manifest_problems.append(
                        f"repository={repo_val!r} (expected {expected_repo!r})"
                    )
            except ValueError as exc:
                manifest_problems.append(str(exc))

            tag_val = manifest_data["tag"]
            derived_version: str | None = None
            derived_vcode: int | None = None
            if not isinstance(tag_val, str) or not _SUPPORTED_TAG_RE.match(tag_val):
                manifest_problems.append(f"invalid tag {tag_val!r}")
            else:
                try:
                    validate_tag_or_version_chars(tag_val, "tag")
                    derived_version = normalize_version_string(tag_val)
                    derived_vcode = compute_version_code(tag_val)
                    manifest_tag = tag_val
                except ValueError as exc:
                    manifest_problems.append(str(exc))
                if expected_tag is not None and tag_val != expected_tag:
                    manifest_problems.append(f"tag={tag_val!r} != --tag {expected_tag!r}")

            ver_val = manifest_data["version"]
            if not isinstance(ver_val, str) or not ver_val:
                manifest_problems.append(f"invalid version {ver_val!r}")
            else:
                if derived_version is not None and ver_val != derived_version:
                    manifest_problems.append(
                        f"version={ver_val!r} != normalized tag {derived_version!r}"
                    )
                if expected_version is not None and ver_val != expected_version:
                    manifest_problems.append(
                        f"version={ver_val!r} != --version {expected_version!r}"
                    )

            vc_val = manifest_data["versionCode"]
            if isinstance(vc_val, bool) or not isinstance(vc_val, int):
                manifest_problems.append(f"versionCode={vc_val!r} must be non-bool int")
            else:
                if derived_vcode is not None and vc_val != derived_vcode:
                    manifest_problems.append(
                        f"versionCode={vc_val} != compute_version_code({tag_val!r})={derived_vcode}"
                    )
                if expected_version_code is not None and vc_val != expected_version_code:
                    manifest_problems.append(
                        f"versionCode={vc_val} != --version-code {expected_version_code}"
                    )

            apk_name = manifest_data["apk"]
            apk_file: Path | None = None
            if (
                not isinstance(apk_name, str)
                or not _APK_FILENAME_RE.match(apk_name)
                or ".." in apk_name
            ):
                manifest_problems.append(f"invalid apk filename {apk_name!r}")
            else:
                if not apk_name.endswith("-githubRelease.apk"):
                    manifest_problems.append(
                        f"apk={apk_name!r} must reference primary githubRelease APK"
                    )
                if manifest_tag is not None:
                    expected_primary = f"Fabushi-Telegram-Mika-{manifest_tag}-githubRelease.apk"
                    if apk_name != expected_primary:
                        manifest_problems.append(
                            f"apk={apk_name!r} != expected {expected_primary!r}"
                        )
                resolved_cand, cand_err = _check_contained_regular_file(
                    resolved_dir / apk_name, resolved_dir, f"apk {apk_name!r}"
                )
                if cand_err is not None or resolved_cand is None:
                    manifest_problems.append(cand_err or f"referenced apk {apk_name!r} invalid")
                else:
                    apk_file = resolved_cand

            sha_val = manifest_data["sha256"]
            if not isinstance(sha_val, str) or not _SHA256_HEX_RE.match(sha_val):
                manifest_problems.append(f"invalid sha256 {sha_val!r}")
            elif apk_file is not None:
                try:
                    actual_sha = sha256_file(apk_file)
                    if sha_val != actual_sha:
                        manifest_problems.append(
                            f"sha256 mismatch for {apk_file.name}: manifest={sha_val} actual={actual_sha}"
                        )
                except OSError as exc:
                    manifest_problems.append(f"unreadable apk {apk_file.name}: {exc}")

            size_val = manifest_data["size"]
            if (
                isinstance(size_val, bool)
                or not isinstance(size_val, int)
                or size_val <= 0
                or size_val > MAX_APK_BYTES
            ):
                manifest_problems.append(
                    f"size={size_val!r} must be non-bool int in 1..{MAX_APK_BYTES}"
                )
            elif apk_file is not None:
                try:
                    actual_size = apk_file.stat().st_size
                    if size_val != actual_size:
                        manifest_problems.append(
                            f"size mismatch for {apk_file.name}: manifest={size_val} actual={actual_size}"
                        )
                except OSError as exc:
                    manifest_problems.append(f"cannot stat apk {apk_file.name}: {exc}")

    results.append(
        CheckResult(manifest_id, False, "; ".join(manifest_problems))
        if manifest_problems
        else CheckResult(
            manifest_id,
            True,
            f"fabushi-android-update.json verified (repo={expected_repo}, tag={manifest_tag})",
        )
    )

    # 2. APK variant completeness (rejecting symlinks & non-regular APK entries)
    variants_id = "APK-VARIANTS-01"
    effective_tag = expected_tag or manifest_tag
    apk_files: list[Path] = []
    all_apk_entry_names: set[str] = set()
    var_problems: list[str] = []

    try:
        apk_glob = sorted(resolved_dir.glob("*.apk"))
    except OSError as exc:
        var_problems.append(f"cannot list apk-dir: {exc}")
        apk_glob = []

    for candidate in apk_glob:
        all_apk_entry_names.add(candidate.name)
        resolved_cand, cand_err = _check_contained_regular_file(
            candidate, resolved_dir, f"APK {candidate.name!r}"
        )
        if cand_err is not None or resolved_cand is None:
            var_problems.append(cand_err or f"invalid APK entry {candidate.name!r}")
            continue
        apk_files.append(resolved_cand)

    valid_apk_names = {p.name for p in apk_files}

    if effective_tag is None:
        var_problems.append("cannot determine release tag from --tag or fabushi-android-update.json")
    else:
        primary_name = f"Fabushi-Telegram-Mika-{effective_tag}-githubRelease.apk"
        if allow_partial_variants:
            required_variants = [primary_name]
        else:
            required_variants = [
                primary_name,
                f"Fabushi-Telegram-Mika-{effective_tag}-release.apk",
                f"Fabushi-Telegram-Mika-{effective_tag}-debug.apk",
            ]
        missing_variants = [v for v in required_variants if v not in valid_apk_names]
        if missing_variants:
            var_problems.append(f"missing required APK variant(s): {', '.join(missing_variants)}")

    if not apk_files:
        var_problems.append("no valid regular .apk files found in apk-dir")

    results.append(
        CheckResult(variants_id, False, "; ".join(var_problems))
        if var_problems
        else CheckResult(
            variants_id,
            True,
            f"Verified {len(apk_files)} APK variant(s) for {effective_tag}: {', '.join(sorted(valid_apk_names))}",
        )
    )

    # 3. SHA256SUMS verification (strict raw bytes, LF-only, symlink-safe)
    sums_id = "APK-SHA256SUMS-01"
    sums_path = resolved_dir / "SHA256SUMS"
    sums_problems: list[str] = []

    resolved_sums, sums_path_err = _check_contained_regular_file(
        sums_path, resolved_dir, "SHA256SUMS"
    )
    if sums_path_err is not None or resolved_sums is None:
        sums_problems.append(sums_path_err or "missing SHA256SUMS")
    else:
        raw_sums: str | None = None
        try:
            raw_sums_bytes = resolved_sums.read_bytes()
            raw_sums = raw_sums_bytes.decode("utf-8")
        except (OSError, UnicodeDecodeError) as exc:
            sums_problems.append(f"unreadable or invalid UTF-8 SHA256SUMS: {exc}")

        if raw_sums is not None:
            if not raw_sums:
                sums_problems.append("SHA256SUMS is empty")
            else:
                if "\r" in raw_sums:
                    sums_problems.append(
                        "SHA256SUMS contains forbidden carriage return (CR/CRLF); strict LF required"
                    )
                if not raw_sums.endswith("\n"):
                    sums_problems.append("SHA256SUMS missing trailing LF newline")
                raw_lines = (
                    raw_sums[:-1].split("\n") if raw_sums.endswith("\n") else raw_sums.split("\n")
                )
                seen: dict[str, str] = {}
                for idx, line in enumerate(raw_lines, start=1):
                    if not line:
                        sums_problems.append(f"SHA256SUMS line {idx} is blank")
                        continue
                    m = _SHA256SUMS_LINE_RE.match(line)
                    if not m:
                        sums_problems.append(
                            f"SHA256SUMS line {idx} violates '<64-hex>  <filename>' format: {line!r}"
                        )
                        continue
                    digest, fname = m.groups()
                    if ".." in fname:
                        sums_problems.append(f"SHA256SUMS line {idx} contains traversal in {fname!r}")
                        continue
                    if fname in seen:
                        sums_problems.append(f"SHA256SUMS duplicate entry for {fname!r}")
                        continue
                    seen[fname] = digest

                expected_covered = all_apk_entry_names | {"fabushi-android-update.json"}
                missing_cov = sorted(expected_covered - set(seen.keys()))
                extra_cov = sorted(set(seen.keys()) - expected_covered)
                if missing_cov:
                    sums_problems.append(f"SHA256SUMS missing entries: {', '.join(missing_cov)}")
                if extra_cov:
                    sums_problems.append(f"SHA256SUMS unexpected entries: {', '.join(extra_cov)}")

                for fname, expected_digest in sorted(seen.items()):
                    resolved_f, f_err = _check_contained_regular_file(
                        resolved_dir / fname, resolved_dir, f"SHA256SUMS entry {fname!r}"
                    )
                    if f_err is not None or resolved_f is None:
                        sums_problems.append(f_err or f"SHA256SUMS referenced file invalid: {fname!r}")
                        continue
                    try:
                        actual_digest = sha256_file(resolved_f)
                    except OSError as exc:
                        sums_problems.append(f"SHA256SUMS unreadable file {fname!r}: {exc}")
                        continue
                    if actual_digest != expected_digest:
                        sums_problems.append(
                            f"SHA256SUMS mismatch for {fname}: expected={expected_digest} actual={actual_digest}"
                        )

    results.append(
        CheckResult(sums_id, False, "; ".join(sums_problems))
        if sums_problems
        else CheckResult(
            sums_id,
            True,
            f"SHA256SUMS verified exact coverage & digests for {len(valid_apk_names) + 1} artifacts",
        )
    )

    # 4. Per-APK binary inspection (strictly on validated regular non-symlink APKs)
    for apk_file in apk_files:
        results.extend(_verify_single_apk(apk_file, resolved_dir=resolved_dir))

    return results


# ---------------------------------------------------------------------------
# Built-In Comprehensive Self-Test Suite (--self-test)
# ---------------------------------------------------------------------------


def _build_synthetic_elf64(
    *,
    e_type: int = _ELF_ET_DYN,
    e_machine: int = _ELF_EM_AARCH64,
    ei_class: int = _ELFCLASS64,
    ei_data: int = _ELFDATA2LSB,
    pt_loads: tuple[int, ...] = (_PAGE_ALIGN_16KB, _PAGE_ALIGN_16KB),
    magic: bytes = _ELF_MAGIC,
    e_phentsize: int = _ELF64_PHDR_MIN_SIZE,
    truncate_phdrs: bool = False,
) -> bytes:
    e_ident = bytearray(16)
    e_ident[0 : len(magic)] = magic[:16]
    e_ident[4] = ei_class
    e_ident[5] = ei_data
    e_ident[6] = 1  # EV_CURRENT

    e_phoff = _ELF64_EHDR_SIZE
    e_phnum = len(pt_loads) if pt_loads else 1
    # If pt_loads is empty, emit 1 non-LOAD PT_NOTE (p_type = 4) header
    ehdr = struct.pack(
        "<16sHHIQQQIHHHHHH",
        bytes(e_ident),
        e_type,
        e_machine,
        1,  # e_version
        0,  # e_entry
        e_phoff,
        0,  # e_shoff
        0,  # e_flags
        _ELF64_EHDR_SIZE,
        e_phentsize,
        e_phnum,
        0,  # e_shentsize
        0,  # e_shnum
        0,  # e_shstrndx
    )
    assert len(ehdr) == _ELF64_EHDR_SIZE

    phdrs = bytearray()
    if pt_loads:
        for align in pt_loads:
            ph = struct.pack(
                "<IIQQQQQQ",
                _ELF_PT_LOAD,
                5,  # PF_R | PF_X
                0,
                0,
                0,
                0x1000,
                0x1000,
                align,
            )
            phdrs.extend(ph)
            if e_phentsize > len(ph):
                phdrs.extend(b"\x00" * (e_phentsize - len(ph)))
    else:
        ph = struct.pack("<IIQQQQQQ", 4, 4, 0, 0, 0, 0x20, 0x20, 4)  # PT_NOTE
        phdrs.extend(ph)

    blob = bytes(ehdr) + bytes(phdrs)
    if truncate_phdrs:
        return blob[:-8]
    return blob


def _build_synthetic_apk(
    apk_path: Path,
    *,
    overrides: dict[str, bytes | None] | None = None,
    rootfs_compress: int = zipfile.ZIP_STORED,
    corrupt_crc_entry: str | None = None,
) -> None:
    entries: dict[str, bytes] = {
        "AndroidManifest.xml": _AXML_MAGIC + b"\x20\x00\x00\x00" + b"\x00" * 24,
        "classes.dex": _DEX_MAGIC + b"035\x00" + b"\x00" * 32,
        "lib/arm64-v8a/libmahayana_app_host.so": _build_synthetic_elf64(
            e_type=_ELF_ET_DYN, e_machine=_ELF_EM_AARCH64
        ),
        "lib/x86_64/libmahayana_app_host.so": _build_synthetic_elf64(
            e_type=_ELF_ET_DYN, e_machine=_ELF_EM_X86_64
        ),
        "lib/arm64-v8a/libmikarun.so": _build_synthetic_elf64(
            e_type=_ELF_ET_DYN, e_machine=_ELF_EM_AARCH64
        ),
        "lib/arm64-v8a/libproot.so": _build_synthetic_elf64(
            e_type=_ELF_ET_DYN, e_machine=_ELF_EM_AARCH64
        ),
        "lib/arm64-v8a/libproot_loader.so": _build_synthetic_elf64(
            e_type=_ELF_ET_EXEC, e_machine=_ELF_EM_AARCH64
        ),
        "assets/runtime/rootfs.tar.xz": _XZ_MAGIC + b"\x00\x01\x69\x22\xde\x36" + b"\x00" * 64,
    }
    if overrides:
        for k, v in overrides.items():
            if v is None:
                entries.pop(k, None)
            else:
                entries[k] = v

    with zipfile.ZipFile(apk_path, "w") as zf:
        for ename, data in entries.items():
            ctype = (
                rootfs_compress
                if ename == "assets/runtime/rootfs.tar.xz"
                else zipfile.ZIP_DEFLATED
            )
            zf.writestr(ename, data, compress_type=ctype)

    if corrupt_crc_entry is not None:
        with zipfile.ZipFile(apk_path, "r") as zf_in:
            info = zf_in.getinfo(corrupt_crc_entry)
            data_offset = (
                info.header_offset + 30 + len(info.filename.encode("utf-8")) + len(info.extra)
            )
        raw = bytearray(apk_path.read_bytes())
        if data_offset < len(raw):
            raw[data_offset] ^= 0xFF
        apk_path.write_bytes(bytes(raw))


def _build_synthetic_release_bundle(
    out_dir: Path,
    *,
    tag: str = "v2.7.0",
    version: str = "2.7.0",
    version_code: int = 20700,
    repository: str = CANONICAL_REPOSITORY,
    variants: tuple[str, ...] = ("githubRelease", "release", "debug"),
    apk_overrides: dict[str, dict[str, bytes | None]] | None = None,
    rootfs_compress: int = zipfile.ZIP_STORED,
    corrupt_crc_entry: str | None = None,
) -> Path:
    out_dir.mkdir(parents=True, exist_ok=True)
    packaged: list[tuple[Path, str]] = []
    for variant in variants:
        apk_name = f"Fabushi-Telegram-Mika-{tag}-{variant}.apk"
        apk_path = out_dir / apk_name
        _build_synthetic_apk(
            apk_path,
            overrides=(apk_overrides or {}).get(variant),
            rootfs_compress=rootfs_compress,
            corrupt_crc_entry=corrupt_crc_entry if variant == "githubRelease" else None,
        )
        packaged.append((apk_path, sha256_file(apk_path)))

    primary_path, primary_sha = packaged[0]
    manifest = {
        "schemaVersion": 1,
        "repository": repository,
        "tag": tag,
        "version": version,
        "versionCode": version_code,
        "apk": primary_path.name,
        "sha256": primary_sha,
        "size": primary_path.stat().st_size,
    }
    manifest_path = out_dir / "fabushi-android-update.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    sha_lines = [f"{digest}  {path.name}" for path, digest in packaged]
    sha_lines.append(f"{sha256_file(manifest_path)}  {manifest_path.name}")
    (out_dir / "SHA256SUMS").write_text("\n".join(sha_lines) + "\n", encoding="utf-8")
    return out_dir


def _write_text(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def _write_bytes(path: Path, content: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content)


def _git_run(repo_root: Path, *args: str) -> None:
    subprocess.run(
        ["git", "-C", str(repo_root), *args],
        check=True,
        capture_output=True,
    )


def _build_synthetic_compliant_repo(repo_root: Path, *, init_git: bool = True) -> None:
    _write_text(
        repo_root / ".gitignore",
        "\n".join(
            [
                "**/target/",
                "mobile/android/app/src/main/jniLibs/*/libmahayana_app_host.so",
                "*.jks",
                "*.keystore",
                "*.p12",
                "release-signing/",
                "dist/",
            ]
        )
        + "\n",
    )

    _write_text(
        repo_root / "mobile/android/rust/Cargo.toml",
        """[workspace]
members = ["mahayana_android_host"]

[profile.dev]
debug = 0
strip = "debuginfo"
incremental = false

[profile.test]
debug = 0
strip = "debuginfo"
incremental = false

[profile.release]
debug = 0
strip = "debuginfo"
incremental = false
""",
    )

    _write_text(
        repo_root / "mobile/android/rust/mahayana_android_host/Cargo.toml",
        """[package]
name = "mahayana_android_host"
version = "2.7.0"
edition = "2021"
license = "Apache-2.0"
""",
    )

    _write_text(
        repo_root / "mobile/android/rust/mahayana_android_host/src/lib.rs",
        """pub fn dispatch(&self, method: &str) -> Value {
    match method {
        "feature.info" => {
            return Ok(json!({
                "platform": "android",
                "runtimeVersion": if self.test_mode { "2.7.0-test" } else { "2.7.0" },
                "desktopParityVersion": "2.7.1",
                "desktopParityCommit": "f4dbe5462d",
            }));
        }
        _ => Ok(json!({})),
    }
}
""",
    )

    _write_text(
        repo_root / "mobile/android/app/build.gradle",
        """android {
    defaultConfig {
        versionCode = (project.findProperty('versionCode') ?: '20700').toString().toInteger()
        versionName = (project.findProperty('versionName') ?: '2.7.0').toString()
        buildConfigField 'boolean', 'GITHUB_UPDATES_ENABLED', 'false'
    }
    androidResources {
        noCompress += 'xz'
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix '.debug'
        }
        release {
            minifyEnabled true
        }
        githubRelease {
            initWith release
            buildConfigField 'boolean', 'GITHUB_UPDATES_ENABLED', 'true'
        }
    }
}
""",
    )

    _write_text(
        repo_root / "mobile/android/mika-agent/build.gradle.kts",
        """val resolvedVersionName: String =
    (project.findProperty("versionName")?.toString()?.trim()?.takeIf { it.isNotEmpty() }) ?: "2.7.0"
val resolvedVersionCode: Int =
    (project.findProperty("versionCode")?.toString()?.trim()?.takeIf { it.isNotEmpty() })
        ?.let { it.toInt() } ?: 20700

android {
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
    androidResources {
        noCompress += "xz"
    }
}
""",
    )

    _write_text(
        repo_root / "mobile/android/app/src/main/AndroidManifest.xml",
        """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <!-- Commented out: <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" /> -->
    <uses-permission android:name="android.permission.INTERNET" />
</manifest>
""",
    )
    _write_text(
        repo_root / "mobile/android/app/src/githubRelease/AndroidManifest.xml",
        """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
</manifest>
""",
    )
    _write_text(
        repo_root / "mobile/android/mika-agent/src/main/AndroidManifest.xml",
        """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
</manifest>
""",
    )

    _write_text(
        repo_root / "scripts/build_rust_android.sh",
        """#!/usr/bin/env bash
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
export CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
""",
    )

    _write_text(
        repo_root / "scripts/package_android_release.py",
        """import argparse
def parse_apk_manifest_version_axml(axml_bytes):
    return ("2.7.0", 20700, False)
def verify_apk_version_parity(apk_path, expected_version, expected_version_code):
    return (expected_version, expected_version_code)
def build_arg_parser():
    parser = argparse.ArgumentParser()
    parser.add_argument("--repository", default="fabushiandroid/fabushi-android")
    return parser
def main():
    verify_apk_version_parity("a.apk", "2.7.0", 20700)
    return 0
""",
    )

    _write_text(
        repo_root / "mobile/android/rust/mahayana_android_host/src/telegram_ext.rs",
        """pub const ROUTES: &[&str] = &[
    "/api/v1/fabushi/usage",
    "/api/v1/fabushi/cron",
    "/api/v1/fabushi/approvals",
    "/api/v1/fabushi/workflows",
    "/api/v1/fabushi/apps/catalog",
    "/api/v1/e2ee/prekeys/count",
    "/api/v1/secret-chats/accept",
    "/api/v1/secret-chats/rekey",
    "/api/v1/secret-chats/destroy",
];
""",
    )
    _write_text(
        repo_root / "mobile/android/rust/mahayana_android_host/src/e2ee.rs",
        'pub const X3DH_INFO: &[u8] = b"gpui-telegram-e2ee-x3dh-v1";\n',
    )
    _write_text(
        repo_root / "mobile/android/rust/mahayana_android_host/src/user_vault.rs",
        'pub const AUTH_VERIFIER_INFO: &[u8] = b"gpui-telegram/auth-verifier/v2";\n',
    )

    _write_bytes(
        repo_root / "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libmikarun.so",
        _build_synthetic_elf64(e_type=_ELF_ET_DYN, e_machine=_ELF_EM_AARCH64),
    )
    _write_bytes(
        repo_root / "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot.so",
        _build_synthetic_elf64(e_type=_ELF_ET_DYN, e_machine=_ELF_EM_AARCH64),
    )
    _write_bytes(
        repo_root / "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot_loader.so",
        _build_synthetic_elf64(e_type=_ELF_ET_EXEC, e_machine=_ELF_EM_AARCH64),
    )
    _write_bytes(
        repo_root / "mobile/android/mika-agent/src/main/assets/runtime/rootfs.tar.xz",
        _XZ_MAGIC + b"\x00\x01\x69\x22\xde\x36" + b"\x00" * 32,
    )
    _write_text(
        repo_root / "mobile/android/mika-agent/src/main/assets/runtime/packages.json",
        '{"alpine": "3.22.7", "version": "3.22.7-test"}\n',
    )

    kt_base = repo_root / "mobile/android/app/src/main/java/com/ombhrum/fabushi"
    test_base = repo_root / "mobile/android/app/src/test/java/com/ombhrum/fabushi"

    _write_text(
        kt_base / "AndroidUpdateViewModel.kt",
        """package com.ombhrum.fabushi
internal object AndroidUpdateValidator {
    const val CANONICAL_REPOSITORY = "fabushiandroid/fabushi-android"
    val TRUSTED_REPOSITORIES: Set<String> = setOf(
        "fabushiandroid/fabushi-android",
        "fabu-android/fabushi-android",
        "bhrumom/fabushi-android",
        "bhrumom/fabushi",
    )
}
class AndroidUpdateViewModel {
    companion object {
        internal const val REPOSITORY = AndroidUpdateValidator.CANONICAL_REPOSITORY
        internal const val RELEASES_API = "https://api.github.com/repos/fabushiandroid/fabushi-android/releases?per_page=100"
    }
}
""",
    )

    _write_text(
        kt_base / "MiniAppWebMcpSurface.kt",
        """package com.ombhrum.fabushi
private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"
private val CAPABILITY_PREFIXES = setOf(
    "offline", "selection", "transfer", "scan", "state", "config", "platform",
    "hotspot", "update", "diagnostics", "compat",
)
internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"
""",
    )
    _write_text(
        kt_base / "MiniAppPlatformBridge.kt",
        """package com.ombhrum.fabushi
object MiniAppPlatformBridge {
    const val RECEIVE_EVENT_SCRIPT = "window.Telegram.WebView.receiveEvent(eventType, eventData)"
}
""",
    )
    _write_text(test_base / "MiniAppWebMcpSurfaceTest.kt", "class MiniAppWebMcpSurfaceTest\n")
    _write_text(
        test_base / "MiniAppWebMcpSecurityContractTest.kt",
        "class MiniAppWebMcpSecurityContractTest\n",
    )

    _write_text(
        kt_base / "telegram/TelegramViewModel.kt",
        """package com.ombhrum.fabushi.telegram
/**
 * KDoc comment mentioning delay(450L) and usedTokens * 0.24 and buildDerivedTraceForMessage
 * /* nested comment mentioning val searchOk = !state.inChatSearchActive */
 */
class TelegramViewModel {
    // Line comment: SlashCommandSuggestion("/hermes", "old")
    private val e2eeGuardCode = "E2EE_PLAINTEXT_FORBIDDEN"
    suspend fun verifyPasscode(passcodeInput: String): Boolean = passcodeInput.isNotEmpty()
    val suggestions = listOf(
        SlashCommandSuggestion("/mika", "Mika"),
        SlashCommandSuggestion("/wallet", "Wallet"),
    )
}
""",
    )
    _write_text(
        kt_base / "telegram/TelegramTheme.kt",
        """package com.ombhrum.fabushi.telegram
fun TelegramChatWallpaperBackground(content: () -> Unit) {
    OpenBotBackdropLayer()
    content()
}
fun OpenBotBackdropLayer() {}
""",
    )
    _write_text(
        kt_base / "telegram/TelegramChatScreen.kt",
        """package com.ombhrum.fabushi.telegram
fun TelegramChatScreen(onVerifyPin: suspend (String) -> Boolean) {
    TelegramChatWallpaperBackground { }
}
""",
    )
    _write_text(
        kt_base / "telegram/TelegramModels.kt",
        """package com.ombhrum.fabushi.telegram
data class RemoteMcpGrantItem(
    val familyId: String,
    val allowedConnectorIds: List<String> = emptyList(),
)
interface MikaBridgeCallbacks {
    fun syncMagpieProviderKey(apiKey: String, defaultModel: String) {}
    fun openWirelessAdbPairing() {}
}
""",
    )
    _write_text(
        kt_base / "mika/TelegramMikaChannelBridge.kt",
        """package com.ombhrum.fabushi.mika
class TelegramMikaChannelBridge {
    fun syncMagpieProviderKey(apiKey: String, defaultModel: String) {
        val role = ModelRole.Main
        println("$role $defaultModel $apiKey")
    }
    fun openWirelessAdbPairing() {
        runCatching { app.openMikaStandaloneActivity(openPhoneSetup = true) }
            .onFailure {
                val fallback = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
                println(fallback)
            }
    }
}
""",
    )

    if init_git:
        _git_run(repo_root, "init", "-q")
        _git_run(repo_root, "config", "user.name", "Verifier Test")
        _git_run(repo_root, "config", "user.email", "verifier@example.invalid")
        _git_run(repo_root, "add", ".")
        _git_run(repo_root, "commit", "-q", "-m", "synthetic compliant v2.7.0 repo")
        # Add intentionally untracked Teamwork artifacts (must NEVER cause false failure!)
        _write_text(repo_root / ".agents/teamwork/scratch.md", "untracked teamwork note\n")
        _write_text(repo_root / "TEST_INFRA.md", "untracked test infra\n")
        _write_text(repo_root / "PROJECT.md", "untracked project\n")


class _SelfTestSuite(unittest.TestCase):
    def _results_by_id(self, results: list[CheckResult]) -> dict[str, CheckResult]:
        return {r.check_id: r for r in results}

    # --- Lexer & Formula Unit Tests ---

    def test_kotlin_comment_stripper_preserves_lines_strings_and_strips_nested(self) -> None:
        src = (
            'val a = "keep // and /* not comment */"\n'
            "val c = '/' // strip delay(450L)\n"
            'val raw = """keep /* raw */ and // raw"""\n'
            "/* outer /* inner delay(450L) */\n"
            "still commented delay(450L) */\n"
            'val tpl = "x ${ /* comment delay(450L) */ "keep" }"\n'
            "fun `user's helper`() {} // delay(450L)\n"
            "val real = delay(450L)\n"
        )
        stripped = strip_kotlin_comments(src)
        self.assertEqual(src.count("\n"), stripped.count("\n"))
        self.assertIn('"keep // and /* not comment */"', stripped)
        self.assertIn('"""keep /* raw */ and // raw"""', stripped)
        self.assertIn('"keep"', stripped)
        self.assertIn("fun `user's helper`() {}", stripped)
        matches = list(re.finditer(r"\bdelay\(450L\)", stripped))
        self.assertEqual(len(matches), 1)
        self.assertEqual(_line_number_at(stripped, matches[0].start()), 8)

        # Verify mask_kotlin_strings hides literal interiors while keeping ${...} code & line numbers
        kt_mask_src = (
            'val spoof = "ModelRole.Main"\n'
            'val tag = "PhoneSetup"\n'
            'val tpl = "k=${map["a}b"]}"\n'
            'val real = ModelRole.Main\n'
        )
        masked = mask_kotlin_strings(kt_mask_src)
        self.assertEqual(len(kt_mask_src), len(masked))
        self.assertEqual(kt_mask_src.count("\n"), masked.count("\n"))
        self.assertNotIn("PhoneSetup", masked)
        self.assertIn("map[", masked)
        self.assertEqual(len(re.findall(r"\bModelRole\.Main\b", masked)), 1)

    def test_extract_braced_block_and_toml_parser_edge_cases(self) -> None:
        # Rust lifetime &'static str + raw string + char literal inside braced block
        rust_src = (
            'match method { "feature.info" => {\n'
            '    let platform: &\'static str = "android";\n'
            '    let brace_char = \'}\';\n'
            '    let raw = r#"not } closing"#;\n'
            '    return Ok(json!({ "desktopParityCommit": "f4dbe5462d" }));\n'
            "} }"
        )
        blk = extract_braced_block(rust_src, r'"feature\.info"\s*=>\s*\{', lang="rust")
        self.assertIsNotNone(blk)
        self.assertIn('"f4dbe5462d"', blk or "")

        # Kotlin nested string template with closing brace inside inner string
        kt_src = (
            'fun openWirelessAdbPairing() {\n'
            '    val label = "key=${map["a}b"]}";\n'
            '    app.openMikaStandaloneActivity(openPhoneSetup = true)\n'
            '}\n'
        )
        bodies = _extract_all_fun_bodies(kt_src, "openWirelessAdbPairing")
        self.assertEqual(len(bodies), 1)
        self.assertIn("openPhoneSetup = true", bodies[0])

        # TOML [[test]] / [[bin]] must NOT bleed into preceding [package] or [profile.release]
        toml_src = (
            '[package]\n'
            'name = "mahayana_android_host"\n'
            'version = "2.7.0"\n'
            'license = "Apache-2.0"\n\n'
            '[[test]]\n'
            'name = "e2e"\n'
            'version = "0.0.1"\n'
            'license = "MIT"\n\n'
            '[profile.release]\n'
            'debug = 0\n'
            'strip = "debuginfo"\n'
            'incremental = false\n\n'
            '[[bin]]\n'
            'name = "helper"\n'
            'debug = 2\n'
        )
        secs = parse_toml_sections(toml_src)
        self.assertEqual(secs["package"]["version"], '"2.7.0"')
        self.assertEqual(secs["package"]["license"], '"Apache-2.0"')
        self.assertEqual(secs["profile.release"]["debug"], "0")

    def test_rust_comment_stripper_preserves_lifetimes_and_raw_strings(self) -> None:
        src = (
            "pub fn f<'a>(s: &'a str) -> &'static str {\n"
            "    // /* fake comment\n"
            '    let r = r#"keep // and /* raw */"#;\n'
            "    /* outer /* nested */ comment */\n"
            "    let ch = '/';\n"
            '    "2.7.0"\n'
            "}\n"
        )
        stripped = strip_rust_comments(src)
        self.assertIn("<'a>", stripped)
        self.assertIn("&'static str", stripped)
        self.assertIn('r#"keep // and /* raw */"#', stripped)
        self.assertIn('"2.7.0"', stripped)
        self.assertNotIn("nested", stripped)

    def test_version_code_formula_positive_and_negative(self) -> None:
        self.assertEqual(compute_version_code("v2.7.0"), 20700)
        self.assertEqual(compute_version_code("2.7.0"), 20700)
        self.assertEqual(compute_version_code("android-v2.6.1"), 20601)
        self.assertEqual(compute_version_code("v2.7.0-rc.1+42"), 20700)
        for bad in ("1.9.9", "v02.7.0", "v2.100.0", "v2.6.100", "v2.6", "../v2.7.0", ""):
            with self.assertRaises(ValueError, msg=f"expected ValueError for {bad!r}"):
                compute_version_code(bad)

    # --- ELF64 Binary Parser Tests ---

    def test_elf64_parser_positive_and_all_negative_mutations(self) -> None:
        ok, _ = verify_elf64_16kb(
            _build_synthetic_elf64(e_type=_ELF_ET_DYN, e_machine=_ELF_EM_AARCH64),
            expected_machine=_ELF_EM_AARCH64,
            allowed_types=frozenset({_ELF_ET_DYN}),
            label="libmahayana_app_host.so",
        )
        self.assertTrue(ok)

        # libproot_loader.so real ET_EXEC passes
        ok, _ = verify_elf64_16kb(
            _build_synthetic_elf64(e_type=_ELF_ET_EXEC, e_machine=_ELF_EM_AARCH64),
            expected_machine=_ELF_EM_AARCH64,
            allowed_types=frozenset({_ELF_ET_EXEC, _ELF_ET_DYN}),
            label="libproot_loader.so",
        )
        self.assertTrue(ok)

        negative_cases: list[tuple[str, bytes, int, frozenset[int]]] = [
            ("truncated", b"\x7fELF" + b"\x00" * 10, _ELF_EM_AARCH64, frozenset({_ELF_ET_DYN})),
            ("bad_magic", _build_synthetic_elf64(magic=b"NOPE"), _ELF_EM_AARCH64, frozenset({_ELF_ET_DYN})),
            ("elf32", _build_synthetic_elf64(ei_class=1), _ELF_EM_AARCH64, frozenset({_ELF_ET_DYN})),
            ("big_endian", _build_synthetic_elf64(ei_data=2), _ELF_EM_AARCH64, frozenset({_ELF_ET_DYN})),
            (
                "et_exec_on_host_so",
                _build_synthetic_elf64(e_type=_ELF_ET_EXEC),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_DYN}),
            ),
            (
                "et_rel_on_loader",
                _build_synthetic_elf64(e_type=1),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_EXEC, _ELF_ET_DYN}),
            ),
            (
                "wrong_machine_arm64",
                _build_synthetic_elf64(e_machine=_ELF_EM_X86_64),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_DYN}),
            ),
            (
                "wrong_machine_x86_64",
                _build_synthetic_elf64(e_machine=_ELF_EM_AARCH64),
                _ELF_EM_X86_64,
                frozenset({_ELF_ET_DYN}),
            ),
            (
                "4kb_align",
                _build_synthetic_elf64(pt_loads=(0x4000, 0x1000)),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_DYN}),
            ),
            (
                "non_pow2_24kb_align",
                _build_synthetic_elf64(pt_loads=(0x6000,)),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_DYN}),
            ),
            (
                "zero_pt_load",
                _build_synthetic_elf64(pt_loads=()),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_DYN}),
            ),
            (
                "truncated_phdrs",
                _build_synthetic_elf64(truncate_phdrs=True),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_DYN}),
            ),
            (
                "bad_phentsize",
                _build_synthetic_elf64(e_phentsize=32),
                _ELF_EM_AARCH64,
                frozenset({_ELF_ET_DYN}),
            ),
        ]
        for label, blob, machine, allowed in negative_cases:
            ok, _ = verify_elf64_16kb(
                blob, expected_machine=machine, allowed_types=allowed, label=label
            )
            self.assertFalse(ok, f"ELF negative case {label!r} unexpectedly passed")

    # --- Static Checks Positive & All 23 Single-Mutation Negative Tests ---

    def test_static_compliant_synthetic_repo_passes_all_23(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            results = run_static_checks(root)
            self.assertEqual(len(results), 23)
            failed = [r for r in results if not r.passed]
            self.assertEqual(failed, [], f"Unexpected static failures: {failed}")

    def test_static_accepts_cargo_pkg_version_and_interpolated_releases_api(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            _write_text(
                root / "mobile/android/rust/mahayana_android_host/src/lib.rs",
                """pub fn dispatch(&self, method: &str) -> Value {
    match method {
        "feature.info" => {
            let platform: &'static str = "android";
            return Ok(json!({
                "platform": platform,
                "runtimeVersion": if self.test_mode {
                    format!("{}-test", env!("CARGO_PKG_VERSION"))
                } else {
                    env!("CARGO_PKG_VERSION").to_string()
                },
                "desktopParityVersion": "2.7.1",
                "desktopParityCommit": "f4dbe5462d",
            }));
        }
        _ => Ok(json!({})),
    }
}
""",
            )
            _write_text(
                root / "mobile/android/app/src/main/java/com/ombhrum/fabushi/AndroidUpdateViewModel.kt",
                """package com.ombhrum.fabushi
internal object AndroidUpdateValidator {
    const val CANONICAL_REPOSITORY = "fabushiandroid/fabushi-android"
    val TRUSTED_REPOSITORIES: Set<String> = setOf(CANONICAL_REPOSITORY, "fabu-android/fabushi-android")
}
class AndroidUpdateViewModel {
    companion object {
        internal const val REPOSITORY = AndroidUpdateValidator.CANONICAL_REPOSITORY
        internal const val RELEASES_API = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100"
    }
}
""",
            )
            _write_text(
                root / "scripts/package_android_release.py",
                """import argparse
DEFAULT_REPOSITORY: str = "fabushiandroid/fabushi-android"
def build_arg_parser():
    parser = argparse.ArgumentParser()
    parser.add_argument("--repository", default=DEFAULT_REPOSITORY)
    return parser
""",
            )
            by_id = self._results_by_id(run_static_checks(root))
            self.assertTrue(by_id["STATIC-PARITY-01"].passed, by_id["STATIC-PARITY-01"].detail)
            self.assertTrue(by_id["STATIC-UPDATER-01"].passed, by_id["STATIC-UPDATER-01"].detail)

    def test_static_valid_refactor_variants_pass(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            kt_base = root / "mobile/android/app/src/main/java/com/ombhrum/fabushi"

            # Non-braced expression match arm in lib.rs
            _write_text(
                root / "mobile/android/rust/mahayana_android_host/src/lib.rs",
                """pub fn dispatch(&self, method: &str) -> Value {
    match method {
        "feature.info" => return Ok(json!({
            "runtimeVersion": env!("CARGO_PKG_VERSION"),
            "desktopParityVersion": "2.7.1",
            "desktopParityCommit": "f4dbe5462d",
        })),
        _ => Ok(json!({})),
    }
}
""",
            )

            # Multiline versionCode/versionName in app/build.gradle
            _write_text(
                root / "mobile/android/app/build.gradle",
                """android {
    defaultConfig {
        versionCode =
            (project.findProperty('versionCode') ?: '20700').toString().toInteger()
        versionName =
            (project.findProperty('versionName') ?: '2.7.0').toString()
        buildConfigField 'boolean', 'GITHUB_UPDATES_ENABLED', 'false'
    }
    androidResources { noCompress += 'xz' }
    packaging { jniLibs { useLegacyPackaging = true } }
    buildTypes {
        debug { applicationIdSuffix '.debug' }
        release { minifyEnabled true }
        githubRelease {
            initWith release
            buildConfigField 'boolean', 'GITHUB_UPDATES_ENABLED', 'true'
        }
    }
}
""",
            )

            # Delegating TelegramMikaChannelBridge -> MikaSyncBridge with : Unit & = expr body
            _write_text(
                kt_base / "mika/TelegramMikaChannelBridge.kt",
                """package com.ombhrum.fabushi.mika
class TelegramMikaChannelBridge(private val sync: MikaSyncBridge) {
    override fun syncMagpieProviderKey(apiKey: String, defaultModel: String): Unit {
        sync.syncMagpieProviderKey(apiKey, defaultModel)
    }
    override fun openWirelessAdbPairing(): Unit = sync.openWirelessAdbPairing()
}
""",
            )
            _write_text(
                kt_base / "mika/MikaSyncBridge.kt",
                """package com.ombhrum.fabushi.mika
class MikaSyncBridge {
    fun syncMagpieProviderKey(apiKey: String, defaultModel: String): Unit {
        val role = ModelRole.Main
        println("$role $defaultModel $apiKey")
    }
    fun openWirelessAdbPairing() = runCatching {
        val tag = "key=${map["a}b"]}"
        app.openMikaStandaloneActivity(openPhoneSetup = true)
    }.onFailure {
        println(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    }
}
""",
            )

            # suspend internal fun + default-call param + nullable suspend onVerifyPin
            _write_text(
                kt_base / "telegram/PasscodeController.kt",
                """package com.ombhrum.fabushi.telegram
class PasscodeController {
    suspend internal fun verifyPasscode(
        pin: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = pin.isNotEmpty() && nowMs > 0L
}
fun PinHost(onVerifyPin: (suspend (pin: String) -> Boolean)? = null) {}
""",
            )

            # Explicit Set<String> type annotation on CAPABILITY_PREFIXES
            _write_text(
                kt_base / "MiniAppWebMcpSurface.kt",
                """package com.ombhrum.fabushi
private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"
private val CAPABILITY_PREFIXES: Set<String> = setOf(
    "offline", "selection", "transfer", "scan", "state", "config", "platform",
    "hotspot", "update", "diagnostics", "compat",
)
internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"
""",
            )

            # Extension fun, long stripped comment before name, and string literal for double-backdrop
            _write_text(
                kt_base / "telegram/TelegramTheme.kt",
                """package com.ombhrum.fabushi.telegram
fun BoxScope.TelegramChatWallpaperBackground(content: () -> Unit) {
    OpenBotBackdropLayer()
    content()
}
fun /* Renders the single canonical chat wallpaper backdrop cleanly */ OpenBotBackdropLayer() {}
""",
            )
            _write_text(
                kt_base / "telegram/TelegramChatScreen.kt",
                """package com.ombhrum.fabushi.telegram
fun TelegramChatScreen(onVerifyPin: suspend (String) -> Boolean) {
    val debugHint = "Replaced OpenBotBackdropLayer( with single wallpaper"
    TelegramChatWallpaperBackground { println(debugHint) }
}
""",
            )

            # git rm --cached on a previously committed forbidden file must PASS
            _write_text(root / ".agents/leak.md", "cleanup test\n")
            _git_run(root, "add", "-f", ".agents/leak.md")
            _git_run(root, "commit", "-q", "-m", "temp commit")
            _git_run(root, "rm", "-q", "--cached", ".agents/leak.md")

            results = run_static_checks(root)
            failed = [r for r in results if not r.passed]
            self.assertEqual(failed, [], f"Valid M2-M5 refactors falsely failed: {failed}")

    def test_static_every_single_check_fails_closed_on_mutation(self) -> None:
        def _mutate_and_assert_fail(check_id: str, mutator: Any) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                mutator(root)
                by_id = self._results_by_id(run_static_checks(root))
                self.assertFalse(
                    by_id[check_id].passed,
                    f"{check_id} failed to reject negative mutation (detail={by_id[check_id].detail})",
                )

        # 1. STATIC-HYGIENE-01 (staged .agents/ + staged .keystore + non-git dir)
        _mutate_and_assert_fail(
            "STATIC-HYGIENE-01", lambda r: _git_run(r, "add", "-f", ".agents/teamwork/scratch.md")
        )

        def _stage_keystore(r: Path) -> None:
            _write_text(r / "release.keystore", "secret")
            _git_run(r, "add", "-f", "release.keystore")

        _mutate_and_assert_fail("STATIC-HYGIENE-01", _stage_keystore)

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root, init_git=False)
            self.assertFalse(_check_static_hygiene(root).passed)

        # 2. STATIC-GITIGNORE-01
        _mutate_and_assert_fail(
            "STATIC-GITIGNORE-01", lambda r: _write_text(r / ".gitignore", "**/target/\n")
        )

        # 3. STATIC-CARGO-PROFILE-01
        _mutate_and_assert_fail(
            "STATIC-CARGO-PROFILE-01",
            lambda r: _write_text(
                r / "mobile/android/rust/Cargo.toml",
                "[profile.dev]\ndebug = 2\nstrip = \"debuginfo\"\nincremental = false\n",
            ),
        )

        # 4. STATIC-MANIFEST-01 (leaked permission & malformed XML)
        _mutate_and_assert_fail(
            "STATIC-MANIFEST-01",
            lambda r: _write_text(
                r / "mobile/android/app/src/main/AndroidManifest.xml",
                '<?xml version="1.0"?><manifest xmlns:android="http://schemas.android.com/apk/res/android">'
                '<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" /></manifest>',
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MANIFEST-01",
            lambda r: _write_text(
                r / "mobile/android/app/src/main/AndroidManifest.xml", "<manifest><broken>"
            ),
        )

        # 5. STATIC-PACKAGING-FLAGS-01
        _mutate_and_assert_fail(
            "STATIC-PACKAGING-FLAGS-01",
            lambda r: _write_text(
                r / "scripts/build_rust_android.sh",
                'export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"\n',
            ),
        )

        # 6. STATIC-MIKA-ELF-01 (4KB aligned & ET_REL on loader)
        _mutate_and_assert_fail(
            "STATIC-MIKA-ELF-01",
            lambda r: _write_bytes(
                r / "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot.so",
                _build_synthetic_elf64(e_type=_ELF_ET_DYN, pt_loads=(0x1000,)),
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MIKA-ELF-01",
            lambda r: _write_bytes(
                r / "mobile/android/mika-agent/src/main/jniLibs/arm64-v8a/libproot_loader.so",
                _build_synthetic_elf64(e_type=1),
            ),
        )

        # 7. STATIC-MIKA-ROOTFS-01 (bad XZ magic & bad packages.json)
        _mutate_and_assert_fail(
            "STATIC-MIKA-ROOTFS-01",
            lambda r: _write_bytes(
                r / "mobile/android/mika-agent/src/main/assets/runtime/rootfs.tar.xz",
                b"NOT_XZ_BYTES",
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MIKA-ROOTFS-01",
            lambda r: _write_text(
                r / "mobile/android/mika-agent/src/main/assets/runtime/packages.json",
                "not json",
            ),
        )

        # 8. STATIC-VERSION-01
        _mutate_and_assert_fail(
            "STATIC-VERSION-01",
            lambda r: _write_text(
                r / "mobile/android/rust/mahayana_android_host/Cargo.toml",
                '[package]\nname = "mahayana_android_host"\nversion = "2.5.0"\nlicense = "Proprietary"\n',
            ),
        )

        # 9. STATIC-PARITY-01
        _mutate_and_assert_fail(
            "STATIC-PARITY-01",
            lambda r: _write_text(
                r / "mobile/android/rust/mahayana_android_host/src/lib.rs",
                'fn f() { match m { "feature.info" => { "runtimeVersion": "2.0.0", "desktopParityVersion": "1.6.6", "desktopParityCommit": "6ca754c" } } }',
            ),
        )

        # 10. STATIC-UPDATER-01
        _mutate_and_assert_fail(
            "STATIC-UPDATER-01",
            lambda r: _write_text(
                r / "scripts/package_android_release.py",
                'import argparse\np = argparse.ArgumentParser()\np.add_argument("--repository", default="fabu-android/fabushi-android")\n',
            ),
        )

        kt_vm = "mobile/android/app/src/main/java/com/ombhrum/fabushi/telegram/TelegramViewModel.kt"
        kt_chat = "mobile/android/app/src/main/java/com/ombhrum/fabushi/telegram/TelegramChatScreen.kt"
        kt_mika = "mobile/android/app/src/main/java/com/ombhrum/fabushi/mika/TelegramMikaChannelBridge.kt"
        kt_mcp = "mobile/android/app/src/main/java/com/ombhrum/fabushi/MiniAppWebMcpSurface.kt"

        # 11. STATIC-NOFAKE-COMPACT-01
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-COMPACT-01",
            lambda r: _write_text(r / kt_vm, "fun compact() { delay(450L) }\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-COMPACT-01",
            lambda r: _write_text(r / kt_vm, "fun compact() { val x = before.usedTokens * 0.24 }\n"),
        )

        # 12. STATIC-NOFAKE-TRACE-01
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-TRACE-01",
            lambda r: _write_text(r / kt_vm, "private fun buildDerivedTraceForMessage() {}\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-TRACE-01",
            lambda r: _write_text(r / kt_vm, "val dur = (450L + tokensEst * 8L)\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-TRACE-01",
            lambda r: _write_text(r / kt_vm, "val dur = 900L + (idx * 350L)\n"),
        )

        # 13. STATIC-NOFAKE-VIDEONOTE-01
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-VIDEONOTE-01",
            lambda r: _write_text(r / kt_vm, 'val t = "⭕ 圆形视频消息 (3s)"\n'),
        )
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-VIDEONOTE-01",
            lambda r: _write_text(r / kt_vm, "val x = mediaSizeBytes = recordedBytes?.size ?: 0\n"),
        )

        # 14. STATIC-ASYNC-PASSCODE-01
        _mutate_and_assert_fail(
            "STATIC-ASYNC-PASSCODE-01",
            lambda r: _write_text(r / kt_vm, "fun verifyPasscode(pin: String): Boolean = false\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-ASYNC-PASSCODE-01",
            lambda r: _write_text(r / kt_chat, "fun S(onVerifyPin: (String) -> Boolean) {}\n"),
        )

        # 15. STATIC-SLASH-CLEAN-01
        _mutate_and_assert_fail(
            "STATIC-SLASH-CLEAN-01",
            lambda r: _write_text(r / kt_vm, 'val s = SlashCommandSuggestion("/hermes", "old")\n'),
        )

        # 16. STATIC-MIKA-BRIDGE-01
        _mutate_and_assert_fail(
            "STATIC-MIKA-BRIDGE-01",
            lambda r: _write_text(
                r / kt_mika,
                "class B {\n"
                "  fun syncMagpieProviderKey() { val x = Role.Main }\n"
                "  fun openWirelessAdbPairing() { openPhoneSetup() }\n"
                "}\n",
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MIKA-BRIDGE-01",
            lambda r: _write_text(
                r / kt_mika,
                "class B {\n"
                "  fun syncMagpieProviderKey() { val x = ModelRole.Main }\n"
                "  fun openWirelessAdbPairing() {\n"
                "    val a = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS\n"
                "    openPhoneSetup()\n"
                "  }\n"
                "}\n",
            ),
        )

        # 17. STATIC-NO-DOUBLE-BACKDROP-01
        _mutate_and_assert_fail(
            "STATIC-NO-DOUBLE-BACKDROP-01",
            lambda r: _write_text(
                r / kt_chat,
                "fun S() { OpenBotBackdropLayer(); TelegramChatWallpaperBackground { } }\n",
            ),
        )

        # 18. STATIC-INCHAT-SEARCH-01
        _mutate_and_assert_fail(
            "STATIC-INCHAT-SEARCH-01",
            lambda r: _write_text(
                r / kt_chat, "val searchOk = !state.inChatSearchActive || q.isBlank()\n"
            ),
        )

        # 19. STATIC-MINIMCP-CONTRACT-01 (missing domain & unauthorized extra domain)
        _mutate_and_assert_fail(
            "STATIC-MINIMCP-CONTRACT-01",
            lambda r: _write_text(
                r / kt_mcp,
                'val a = "fabushi.miniapp.tools.v1"\nval b = "offline.capabilities"\n'
                'private val CAPABILITY_PREFIXES = setOf("offline", "shell")\n',
            ),
        )

        # 20. STATIC-V270-CANONICAL-API-01 (missing canonical /api/v1/fabushi/* or broken HKDF separator)
        _mutate_and_assert_fail(
            "STATIC-V270-CANONICAL-API-01",
            lambda r: _write_text(
                r / "mobile/android/rust/mahayana_android_host/src/telegram_ext.rs",
                'pub const ROUTES: &[&str] = &["/api/v1/hermes/usage"];\n',
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-V270-CANONICAL-API-01",
            lambda r: _write_text(
                r / "mobile/android/rust/mahayana_android_host/src/e2ee.rs",
                'pub const X3DH_INFO: &[u8] = b"renamed-breakage";\n',
            ),
        )

        # 21. STATIC-V270-WEBVIEW-E2EE-MCP-01 (missing receiveEvent / E2EE guard / allowedConnectorIds)
        _mutate_and_assert_fail(
            "STATIC-V270-WEBVIEW-E2EE-MCP-01",
            lambda r: _write_text(
                r / "mobile/android/app/src/main/java/com/ombhrum/fabushi/MiniAppPlatformBridge.kt",
                "object EmptyBridge\n",
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-V270-WEBVIEW-E2EE-MCP-01",
            lambda r: _write_text(
                r / kt_vm,
                "class TelegramViewModel { suspend fun verifyPasscode(p: String): Boolean = true }\n",
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-V270-WEBVIEW-E2EE-MCP-01",
            lambda r: _write_text(
                r / "mobile/android/app/src/main/java/com/ombhrum/fabushi/telegram/TelegramModels.kt",
                "interface Empty\n",
            ),
        )

        # 22. STATIC-V270-NO-DEPRECATIONS-01 (deprecated ClickableText & Path.quadraticBezierTo)
        _mutate_and_assert_fail(
            "STATIC-V270-NO-DEPRECATIONS-01",
            lambda r: _write_text(r / kt_chat, "fun S() { ClickableText(text = t) {} }\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-V270-NO-DEPRECATIONS-01",
            lambda r: _write_text(r / kt_chat, "fun S(p: Path) { p.quadraticBezierTo(1f, 2f, 3f, 4f) }\n"),
        )

        # 23. STATIC-V270-APK-PARITY-GUARD-01 (missing parity guard call in package_android_release.py)
        _mutate_and_assert_fail(
            "STATIC-V270-APK-PARITY-GUARD-01",
            lambda r: _write_text(
                r / "scripts/package_android_release.py",
                'import argparse\ndef build_arg_parser():\n    p = argparse.ArgumentParser()\n    p.add_argument("--repository", default="fabushiandroid/fabushi-android")\n    return p\n',
            ),
        )

    def test_static_adversarial_bypasses_fail_closed(self) -> None:
        def _mutate_and_assert_fail(check_id: str, label: str, mutator: Any) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                mutator(root)
                by_id = self._results_by_id(run_static_checks(root))
                self.assertFalse(
                    by_id[check_id].passed,
                    f"Bypass {label!r} evaded {check_id} (detail={by_id[check_id].detail})",
                )

        kt_base = "mobile/android/app/src/main/java/com/ombhrum/fabushi"
        kt_vm = f"{kt_base}/telegram/TelegramViewModel.kt"
        kt_chat = f"{kt_base}/telegram/TelegramChatScreen.kt"
        kt_mika = f"{kt_base}/mika/TelegramMikaChannelBridge.kt"
        kt_mcp = f"{kt_base}/MiniAppWebMcpSurface.kt"
        kt_upd = f"{kt_base}/AndroidUpdateViewModel.kt"

        # Manifest bypasses: uses-permission-sdk-23 leak, tools:node="remove", missing android: ns
        _mutate_and_assert_fail(
            "STATIC-MANIFEST-01",
            "uses_permission_sdk_23_leak",
            lambda r: _write_text(
                r / "mobile/android/app/src/main/AndroidManifest.xml",
                '<?xml version="1.0"?><manifest xmlns:android="http://schemas.android.com/apk/res/android">'
                '<uses-permission-sdk-23 android:name="android.permission.REQUEST_INSTALL_PACKAGES" /></manifest>',
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MANIFEST-01",
            "githubRelease_tools_node_remove",
            lambda r: _write_text(
                r / "mobile/android/app/src/githubRelease/AndroidManifest.xml",
                '<?xml version="1.0"?><manifest xmlns:android="http://schemas.android.com/apk/res/android" '
                'xmlns:tools="http://schemas.android.com/tools">'
                '<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" tools:node="remove" /></manifest>',
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MANIFEST-01",
            "githubRelease_missing_android_ns",
            lambda r: _write_text(
                r / "mobile/android/app/src/githubRelease/AndroidManifest.xml",
                '<?xml version="1.0"?><manifest xmlns:android="http://schemas.android.com/apk/res/android">'
                '<uses-permission name="android.permission.REQUEST_INSTALL_PACKAGES" /></manifest>',
            ),
        )

        # Updater bypass: stale REPOSITORY with interpolated $REPOSITORY
        _mutate_and_assert_fail(
            "STATIC-UPDATER-01",
            "stale_REPOSITORY_interpolated",
            lambda r: _write_text(
                r / kt_upd,
                'package com.ombhrum.fabushi\n'
                'internal object AndroidUpdateValidator {\n'
                '  const val CANONICAL_REPOSITORY = "fabushiandroid/fabushi-android"\n'
                '  val TRUSTED_REPOSITORIES = setOf("fabushiandroid/fabushi-android")\n'
                '}\n'
                'class AndroidUpdateViewModel { companion object {\n'
                '  internal const val REPOSITORY = "fabu-android/fabushi-android"\n'
                '  internal const val RELEASES_API = "https://api.github.com/repos/$REPOSITORY/releases?per_page=100"\n'
                '} }\n',
            ),
        )

        # Mika bridge bypasses: file-wide string spoof, string "PhoneSetup", openPhoneSetup = false
        _mutate_and_assert_fail(
            "STATIC-MIKA-BRIDGE-01",
            "file_wide_ModelRole_Main_string_spoof",
            lambda r: _write_text(
                r / kt_mika,
                'class B {\n'
                '  private val decoy = "ModelRole.Main"\n'
                '  fun syncMagpieProviderKey() { val role = Role.Main }\n'
                '  fun openWirelessAdbPairing() { app.openMikaStandaloneActivity(openPhoneSetup = true) }\n'
                '}\n',
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MIKA-BRIDGE-01",
            "adb_string_PhoneSetup_spoof",
            lambda r: _write_text(
                r / kt_mika,
                'class B {\n'
                '  fun syncMagpieProviderKey() { val role = ModelRole.Main }\n'
                '  fun openWirelessAdbPairing() {\n'
                '    val logTag = "PhoneSetup"\n'
                '    app.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))\n'
                '  }\n'
                '}\n',
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-MIKA-BRIDGE-01",
            "openPhoneSetup_false",
            lambda r: _write_text(
                r / kt_mika,
                'class B {\n'
                '  fun syncMagpieProviderKey() { val role = ModelRole.Main }\n'
                '  fun openWirelessAdbPairing() { app.openMikaStandaloneActivity(openPhoneSetup = false) }\n'
                '}\n',
            ),
        )

        # MiniMCP bypass: uppercase & symbol unauthorized prefixes
        _mutate_and_assert_fail(
            "STATIC-MINIMCP-CONTRACT-01",
            "uppercase_symbol_prefixes",
            lambda r: _write_text(
                r / kt_mcp,
                'val a = "fabushi.miniapp.tools.v1"\nval b = "offline.capabilities"\n'
                'private val CAPABILITY_PREFIXES = setOf(\n'
                '  "offline", "selection", "transfer", "scan", "state", "config", "platform",\n'
                '  "hotspot", "update", "diagnostics", "compat", "SHELL", "system:exec", "*",\n'
                ')\n',
            ),
        )

        # Compact, Trace, VideoNote, Passcode, Slash, Gitignore, Shell-comment bypasses
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-COMPACT-01",
            "delay_space_and_0_24f",
            lambda r: _write_text(r / kt_vm, "suspend fun c(usedTokens: Int) { delay (450L); val x = usedTokens * 0.24f }\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-TRACE-01",
            "parenthesized_450L_plus_tokens_8L",
            lambda r: _write_text(r / kt_vm, "fun est(tokens: Long) = 450L + (tokens * 8L)\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-NOFAKE-VIDEONOTE-01",
            "toLong_0L_fallback",
            lambda r: _write_text(r / kt_vm, "val x = mediaSizeBytes = recordedBytes?.size?.toLong() ?: 0L\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-ASYNC-PASSCODE-01",
            "named_param_onVerifyPin",
            lambda r: _write_text(r / kt_chat, "fun Host(onVerifyPin: (pin: String) -> Boolean) {}\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-ASYNC-PASSCODE-01",
            "nullable_onVerifyPin",
            lambda r: _write_text(r / kt_chat, "fun Host(onVerifyPin: ((String) -> Boolean)? = null) {}\n"),
        )
        _mutate_and_assert_fail(
            "STATIC-ASYNC-PASSCODE-01",
            "default_call_verifyPasscode",
            lambda r: _write_text(
                r / kt_vm,
                "fun verifyPasscode(pin: String, nowMs: Long = System.currentTimeMillis()): Boolean = false\n",
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-SLASH-CLEAN-01",
            "named_arg_slash_suggestion",
            lambda r: _write_text(
                r / kt_vm, 'val s = SlashCommandSuggestion(command = "/hermes", description = "old")\n'
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-GITIGNORE-01",
            "negated_gitignore_rules",
            lambda r: _write_text(
                r / ".gitignore",
                "!**/target/\n!libmahayana_app_host.so\n!*.jks\n!*.keystore\n!*.p12\n!release-signing/\n!dist/\n",
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-GITIGNORE-01",
            "re_include_dist_negation",
            lambda r: _write_text(
                r / ".gitignore",
                (r / ".gitignore").read_text(encoding="utf-8") + "!dist/\n",
            ),
        )
        _mutate_and_assert_fail(
            "STATIC-PACKAGING-FLAGS-01",
            "inline_shell_comment_16kb_flags",
            lambda r: _write_text(
                r / "scripts/build_rust_android.sh",
                'export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="" # -Wl,-z,max-page-size=16384\n'
                'export CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS="" # -Wl,-z,max-page-size=16384\n',
            ),
        )

    # --- APK Binary & Release Bundle Positive + Negative Tests ---

    def test_apk_compliant_full_3_variant_and_partial_bundles(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "dist")
            results = run_apk_checks(
                bundle,
                expected_tag="v2.7.0",
                expected_version="2.7.0",
                expected_version_code=20700,
            )
            failed = [r for r in results if not r.passed]
            self.assertEqual(failed, [], f"Unexpected APK failures: {failed}")
            # 3 bundle checks + 3 APKs * 3 checks = 12 checks
            self.assertEqual(len(results), 12)

        with tempfile.TemporaryDirectory() as tmp:
            partial = _build_synthetic_release_bundle(
                Path(tmp) / "dist_partial", variants=("githubRelease",)
            )
            # Without --allow-partial-variants -> FAIL
            by_id_strict = self._results_by_id(run_apk_checks(partial, expected_tag="v2.7.0"))
            self.assertFalse(by_id_strict["APK-VARIANTS-01"].passed)
            # With --allow-partial-variants -> PASS
            results_partial = run_apk_checks(
                partial, expected_tag="v2.7.0", allow_partial_variants=True
            )
            self.assertTrue(all(r.passed for r in results_partial))

    def test_apk_binary_corruptions_fail_closed(self) -> None:
        binary_cases: list[tuple[str, str, dict[str, Any]]] = [
            ("deflated_rootfs", "APK-ROOTFS-", {"rootfs_compress": zipfile.ZIP_DEFLATED}),
            (
                "empty_rootfs",
                "APK-ROOTFS-",
                {"apk_overrides": {"githubRelease": {"assets/runtime/rootfs.tar.xz": b""}}},
            ),
            (
                "bad_xz_magic",
                "APK-ROOTFS-",
                {"apk_overrides": {"githubRelease": {"assets/runtime/rootfs.tar.xz": b"NOT_XZ"}}},
            ),
            (
                "missing_x86_64_so",
                "APK-ELF16K-",
                {"apk_overrides": {"githubRelease": {"lib/x86_64/libmahayana_app_host.so": None}}},
            ),
            (
                "4kb_aligned_arm64_so",
                "APK-ELF16K-",
                {
                    "apk_overrides": {
                        "githubRelease": {
                            "lib/arm64-v8a/libmahayana_app_host.so": _build_synthetic_elf64(
                                pt_loads=(0x1000,)
                            )
                        }
                    }
                },
            ),
            (
                "wrong_machine_so",
                "APK-ELF16K-",
                {
                    "apk_overrides": {
                        "githubRelease": {
                            "lib/arm64-v8a/libmikarun.so": _build_synthetic_elf64(
                                e_machine=_ELF_EM_X86_64
                            )
                        }
                    }
                },
            ),
            (
                "missing_classes_dex",
                "APK-ARCHIVE-",
                {"apk_overrides": {"githubRelease": {"classes.dex": None}}},
            ),
            (
                "bad_dex_magic",
                "APK-ARCHIVE-",
                {"apk_overrides": {"githubRelease": {"classes.dex": b"BAD!035\x00" + b"\x00" * 16}}},
            ),
            (
                "bad_axml_magic",
                "APK-ARCHIVE-",
                {"apk_overrides": {"githubRelease": {"AndroidManifest.xml": b"<manifest/>"}}},
            ),
            ("corrupt_zip_crc", "APK-ARCHIVE-", {"corrupt_crc_entry": "classes.dex"}),
        ]

        for label, expected_prefix, kwargs in binary_cases:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label, **kwargs)
                results = run_apk_checks(bundle, expected_tag="v2.7.0")
                failed_target = [
                    r for r in results if not r.passed and r.check_id.startswith(expected_prefix)
                ]
                self.assertTrue(
                    len(failed_target) >= 1,
                    f"APK binary corruption case {label!r} did not fail any {expected_prefix}* check",
                )

    def test_apk_adversarial_shadowing_crlf_symlinks_lfh_and_json_resilience(self) -> None:
        def _rewrap_bundle_hashes(bundle: Path) -> None:
            apks = sorted(p for p in bundle.glob("*.apk") if not p.is_symlink() and p.is_file())
            primary = next(p for p in apks if p.name.endswith("-githubRelease.apk"))
            manifest_path = bundle / "fabushi-android-update.json"
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            data["sha256"] = sha256_file(primary)
            data["size"] = primary.stat().st_size
            manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            sha_lines = [f"{sha256_file(p)}  {p.name}" for p in apks]
            sha_lines.append(f"{sha256_file(manifest_path)}  {manifest_path.name}")
            (bundle / "SHA256SUMS").write_bytes(("\n".join(sha_lines) + "\n").encode("utf-8"))

        # 1. Duplicate ZIP entry shadowing (Entry #1 malicious, Entry #2 valid)
        shadow_cases = [
            (
                "dup_4kb_elf",
                "lib/arm64-v8a/libmahayana_app_host.so",
                _build_synthetic_elf64(pt_loads=(0x1000,)),
                zipfile.ZIP_DEFLATED,
                "APK-ELF16K-",
            ),
            (
                "dup_deflated_rootfs",
                "assets/runtime/rootfs.tar.xz",
                b"FAKE_COMPRESSED_ROOTFS",
                zipfile.ZIP_DEFLATED,
                "APK-ROOTFS-",
            ),
            (
                "dup_bad_axml",
                "AndroidManifest.xml",
                b"<manifest>PLAIN_TEXT_EVIL</manifest>",
                zipfile.ZIP_DEFLATED,
                "APK-ARCHIVE-",
            ),
            (
                "dup_bad_dex",
                "classes.dex",
                b"EVIL_NOT_DEX_BYTES",
                zipfile.ZIP_DEFLATED,
                "APK-ARCHIVE-",
            ),
        ]
        for label, entry_name, evil_bytes, evil_ctype, expected_prefix in shadow_cases:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                with zipfile.ZipFile(primary, "r") as zf_in:
                    orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    with zipfile.ZipFile(primary, "w") as zf_out:
                        zf_out.writestr(entry_name, evil_bytes, compress_type=evil_ctype)
                        for info, payload in orig_items:
                            zf_out.writestr(info.filename, payload, compress_type=info.compress_type)
                _rewrap_bundle_hashes(bundle)
                results = run_apk_checks(bundle, expected_tag="v2.7.0")
                by_id = self._results_by_id(results)
                self.assertFalse(
                    by_id[f"APK-ARCHIVE-{primary.name}"].passed,
                    f"Duplicate shadowing {label!r} evaded APK-ARCHIVE",
                )
                self.assertTrue(
                    any(not r.passed and r.check_id.startswith(expected_prefix) for r in results),
                    f"Duplicate shadowing {label!r} evaded {expected_prefix}",
                )

        # 2. ZIP LFH compress_method=8 vs CDH compress_type=0 mismatch on rootfs.tar.xz
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "lfh_mismatch")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf_info = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
                lfh_off = rf_info.header_offset
            raw_apk = bytearray(primary.read_bytes())
            struct.pack_into("<H", raw_apk, lfh_off + 8, zipfile.ZIP_DEFLATED)
            primary.write_bytes(bytes(raw_apk))
            _rewrap_bundle_hashes(bundle)
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            self.assertFalse(by_id[f"APK-ROOTFS-{primary.name}"].passed)

        # 3. SHA256SUMS CRLF and lone CR must fail closed
        for label, replacement in (("crlf", b"\r\n"), ("lone_cr", b"\r")):
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                sums = bundle / "SHA256SUMS"
                sums.write_bytes(sums.read_bytes().replace(b"\n", replacement))
                by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
                self.assertFalse(
                    by_id["APK-SHA256SUMS-01"].passed, f"SHA256SUMS {label} unexpectedly passed"
                )

        # 4. Symlink escapes (SHA256SUMS, manifest, release.apk) & intra-dir symlink alias
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            outside = root / "outside"
            outside.mkdir()
            bundle = _build_synthetic_release_bundle(root / "sym_sums")
            ext_sums = outside / "external_SHA256SUMS"
            ext_sums.write_bytes((bundle / "SHA256SUMS").read_bytes())
            (bundle / "SHA256SUMS").unlink()
            (bundle / "SHA256SUMS").symlink_to(ext_sums)
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            self.assertFalse(by_id["APK-SHA256SUMS-01"].passed)

            bundle2 = _build_synthetic_release_bundle(root / "sym_manifest")
            ext_man = outside / "external_manifest.json"
            ext_man.write_bytes((bundle2 / "fabushi-android-update.json").read_bytes())
            (bundle2 / "fabushi-android-update.json").unlink()
            (bundle2 / "fabushi-android-update.json").symlink_to(ext_man)
            by_id2 = self._results_by_id(run_apk_checks(bundle2, expected_tag="v2.7.0"))
            self.assertFalse(by_id2["APK-UPDATE-MANIFEST-01"].passed)

            bundle3 = _build_synthetic_release_bundle(root / "sym_release_alias")
            rel_apk = bundle3 / "Fabushi-Telegram-Mika-v2.7.0-release.apk"
            gh_apk = bundle3 / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            rel_apk.unlink()
            rel_apk.symlink_to(gh_apk.name)
            by_id3 = self._results_by_id(run_apk_checks(bundle3, expected_tag="v2.7.0"))
            self.assertFalse(by_id3["APK-VARIANTS-01"].passed)
            self.assertFalse(by_id3["APK-SHA256SUMS-01"].passed)

        # 5. Manifest strict schema: extra unknown key, >128 KiB size, duplicate JSON key
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "extra_key")
            mp = bundle / "fabushi-android-update.json"
            data = json.loads(mp.read_text(encoding="utf-8"))
            data["injectedUnknownKey"] = "sneaky"
            mp.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            self.assertFalse(by_id["APK-UPDATE-MANIFEST-01"].passed)

        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "oversize_manifest")
            mp = bundle / "fabushi-android-update.json"
            raw = mp.read_text(encoding="utf-8")
            mp.write_text(raw + (" " * (MAX_MANIFEST_BYTES + 256)) + "\n", encoding="utf-8")
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            self.assertFalse(by_id["APK-UPDATE-MANIFEST-01"].passed)

        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "dup_json_key")
            mp = bundle / "fabushi-android-update.json"
            raw = mp.read_text(encoding="utf-8")
            dup_raw = raw.replace('"schemaVersion": 1,', '"schemaVersion": 999,\n  "schemaVersion": 1,', 1)
            mp.write_text(dup_raw, encoding="utf-8")
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            self.assertFalse(by_id["APK-UPDATE-MANIFEST-01"].passed)

        # 6. Crash resilience under --json (invalid UTF-8 SHA256SUMS, ELOOP symlinks, chmod 000)
        def _assert_clean_json_fail(bundle: Path, target_check: str) -> None:
            out = io.StringIO()
            err = io.StringIO()
            rc = main(
                ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"],
                stdout=out,
                stderr=err,
            )
            self.assertEqual(rc, 1, f"expected rc=1, stderr={err.getvalue()!r}")
            payload = json.loads(out.getvalue())
            self.assertFalse(payload["passed"])
            checks = {c["id"]: c for c in payload["checks"]}
            self.assertEqual(checks[target_check]["status"], "FAIL")

        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "bad_utf8_sums")
            (bundle / "SHA256SUMS").write_bytes(b"\xff\xfe\x00\x01\n")
            _assert_clean_json_fail(bundle, "APK-SHA256SUMS-01")

        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "eloop_manifest")
            mp = bundle / "fabushi-android-update.json"
            mp.unlink()
            mp.symlink_to("fabushi-android-update.json")
            _assert_clean_json_fail(bundle, "APK-UPDATE-MANIFEST-01")

        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "eloop_apk")
            gh = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            gh.unlink()
            gh.symlink_to(gh.name)
            _assert_clean_json_fail(bundle, "APK-UPDATE-MANIFEST-01")

        if os.geteuid() != 0:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / "chmod_000_apk")
                gh = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                mp = bundle / "fabushi-android-update.json"
                os.chmod(gh, 0)
                try:
                    _assert_clean_json_fail(bundle, "APK-UPDATE-MANIFEST-01")
                finally:
                    os.chmod(gh, 0o644)
                os.chmod(mp, 0)
                try:
                    _assert_clean_json_fail(bundle, "APK-UPDATE-MANIFEST-01")
                finally:
                    os.chmod(mp, 0o644)

    def test_apk_manifest_and_sha256sums_corruptions_fail_closed(self) -> None:
        def _run_manifest_mutation(label: str, mutator: Any, target_check: str) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                mutator(bundle)
                by_id = self._results_by_id(
                    run_apk_checks(
                        bundle,
                        expected_tag="v2.7.0",
                        expected_version="2.7.0",
                        expected_version_code=20700,
                    )
                )
                self.assertFalse(
                    by_id[target_check].passed,
                    f"Manifest/SHA256 mutation {label!r} unexpectedly passed {target_check}",
                )

        def _edit_manifest(bundle: Path, updates: dict[str, Any]) -> None:
            p = bundle / "fabushi-android-update.json"
            data = json.loads(p.read_text(encoding="utf-8"))
            data.update(updates)
            p.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")

        _run_manifest_mutation(
            "bool_schema_version",
            lambda b: _edit_manifest(b, {"schemaVersion": True}),
            "APK-UPDATE-MANIFEST-01",
        )
        _run_manifest_mutation(
            "wrong_schema_version",
            lambda b: _edit_manifest(b, {"schemaVersion": 2}),
            "APK-UPDATE-MANIFEST-01",
        )
        _run_manifest_mutation(
            "wrong_repo",
            lambda b: _edit_manifest(b, {"repository": "fabu-android/fabushi-android"}),
            "APK-UPDATE-MANIFEST-01",
        )
        _run_manifest_mutation(
            "wrong_version_code",
            lambda b: _edit_manifest(b, {"versionCode": 20500}),
            "APK-UPDATE-MANIFEST-01",
        )
        _run_manifest_mutation(
            "apk_path_traversal",
            lambda b: _edit_manifest(b, {"apk": "../escape-githubRelease.apk"}),
            "APK-UPDATE-MANIFEST-01",
        )
        _run_manifest_mutation(
            "wrong_sha256",
            lambda b: _edit_manifest(b, {"sha256": "0" * 64}),
            "APK-UPDATE-MANIFEST-01",
        )
        _run_manifest_mutation(
            "wrong_size",
            lambda b: _edit_manifest(b, {"size": 1}),
            "APK-UPDATE-MANIFEST-01",
        )

        # SHA256SUMS mutations
        _run_manifest_mutation(
            "single_space_separator",
            lambda b: (b / "SHA256SUMS").write_text(
                (b / "SHA256SUMS").read_text(encoding="utf-8").replace("  ", " "),
                encoding="utf-8",
            ),
            "APK-SHA256SUMS-01",
        )
        _run_manifest_mutation(
            "missing_manifest_line",
            lambda b: (b / "SHA256SUMS").write_text(
                "\n".join(
                    line
                    for line in (b / "SHA256SUMS").read_text(encoding="utf-8").splitlines()
                    if "fabushi-android-update.json" not in line
                )
                + "\n",
                encoding="utf-8",
            ),
            "APK-SHA256SUMS-01",
        )
        _run_manifest_mutation(
            "duplicate_line",
            lambda b: (b / "SHA256SUMS").write_text(
                (b / "SHA256SUMS").read_text(encoding="utf-8")
                + (b / "SHA256SUMS").read_text(encoding="utf-8").splitlines()[0]
                + "\n",
                encoding="utf-8",
            ),
            "APK-SHA256SUMS-01",
        )
        _run_manifest_mutation(
            "digest_mismatch",
            lambda b: (b / "SHA256SUMS").write_text(
                "f" * 64 + (b / "SHA256SUMS").read_text(encoding="utf-8")[64:],
                encoding="utf-8",
            ),
            "APK-SHA256SUMS-01",
        )

    # --- CLI Exit Codes & --json Output Tests ---

    def test_cli_exit_codes_and_json_output(self) -> None:
        # Invalid argument combinations -> exit 2
        for bad_argv in (
            [],
            ["--mode=apk"],
            ["--mode=apk", "--apk-dir=/nonexistent/path/for/verifier"],
            ["--mode=static", "--self-test"],
            ["--mode=static", "--repo-root=/nonexistent/repo/for/verifier"],
            ["--mode=apk", "--apk-dir=/tmp", "--version-code=abc"],
        ):
            buf_out = io.StringIO()
            buf_err = io.StringIO()
            rc = main(bad_argv, stdout=buf_out, stderr=buf_err)
            self.assertEqual(rc, 2, f"argv={bad_argv!r} returned {rc} (expected 2)")

        # Valid static --json -> exit 0 + parseable JSON
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            out = io.StringIO()
            rc = main(["--mode=static", f"--repo-root={root}", "--json"], stdout=out, stderr=io.StringIO())
            self.assertEqual(rc, 0)
            payload = json.loads(out.getvalue())
            self.assertEqual(payload["mode"], "static")
            self.assertTrue(payload["passed"])
            self.assertEqual(payload["summary"]["total"], 23)
            self.assertEqual(payload["summary"]["failed"], 0)

            # Mutate -> exit 1 + parseable JSON
            _write_text(root / ".gitignore", "")
            out_fail = io.StringIO()
            rc_fail = main(
                ["--mode=static", f"--repo-root={root}", "--json"],
                stdout=out_fail,
                stderr=io.StringIO(),
            )
            self.assertEqual(rc_fail, 1)
            payload_fail = json.loads(out_fail.getvalue())
            self.assertFalse(payload_fail["passed"])
            self.assertGreaterEqual(payload_fail["summary"]["failed"], 1)

    def test_apk_lfh_full_validation_and_valid_zip_variants(self) -> None:
        def _rewrap_bundle_hashes(bundle: Path) -> None:
            apks = sorted(p for p in bundle.glob("*.apk") if not p.is_symlink() and p.is_file())
            primary = next(p for p in apks if p.name.endswith("-githubRelease.apk"))
            manifest_path = bundle / "fabushi-android-update.json"
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            data["sha256"] = sha256_file(primary)
            data["size"] = primary.stat().st_size
            manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            sha_lines = [f"{sha256_file(p)}  {p.name}" for p in apks]
            sha_lines.append(f"{sha256_file(manifest_path)}  {manifest_path.name}")
            (bundle / "SHA256SUMS").write_bytes(("\n".join(sha_lines) + "\n").encode("utf-8"))

        # Positive 1: Valid zipalign-style 0xD935 LFH extra field (N-ZIP-01)
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "zipalign_extra")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    zi = zipfile.ZipInfo(info.filename)
                    zi.compress_type = info.compress_type
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        zi.extra = struct.pack("<HH8s", 0xD935, 8, b"\x00" * 8)
                    zf_out.writestr(zi, payload, compress_type=info.compress_type)
            _rewrap_bundle_hashes(bundle)
            results = run_apk_checks(bundle, expected_tag="v2.7.0")
            self.assertEqual([r for r in results if not r.passed], [], f"zipalign extra failed: {results}")

        # Positive 2: Valid ZIP64 entry (N-ZIP-02)
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "valid_zip64")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        with zf_out.open(info.filename, "w", force_zip64=True) as wfh:
                            wfh.write(payload)
                    else:
                        zf_out.writestr(info.filename, payload, compress_type=info.compress_type)
            _rewrap_bundle_hashes(bundle)
            results = run_apk_checks(bundle, expected_tag="v2.7.0")
            self.assertEqual([r for r in results if not r.passed], [], f"valid ZIP64 failed: {results}")

        # Negative (IT6-FIX-01): Prepended SFX ZIP (concat = 16, N-ZIP-03) MUST fail closed on all 3 checks
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "prepended_zip")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            primary.write_bytes((b"\x00" * 16) + primary.read_bytes())
            _rewrap_bundle_hashes(bundle)
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                res = by_id[f"{pref}-{primary.name}"]
                self.assertFalse(res.passed, f"Prepended concat=16 APK evaded {pref}: {res}")
                self.assertIn("concat", res.detail)

        # Positive 4: Valid streaming ZIP with data descriptor (flags & 0x0008, W3-02d)
        class _NonSeekableSink(io.RawIOBase):
            def __init__(self) -> None:
                self._buf = bytearray()

            def writable(self) -> bool:
                return True

            def seekable(self) -> bool:
                return False

            def write(self, b: Any) -> int:
                view = memoryview(b)
                self._buf.extend(view)
                return len(view)

            def getvalue(self) -> bytes:
                return bytes(self._buf)

        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "streaming_zip")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            sink = _NonSeekableSink()
            with zipfile.ZipFile(sink, "w") as zf_out:
                for info, payload in orig_items:
                    zi = zipfile.ZipInfo(info.filename)
                    zi.compress_type = info.compress_type
                    with zf_out.open(zi, "w") as wfh:
                        wfh.write(payload)
            primary.write_bytes(sink.getvalue())
            _rewrap_bundle_hashes(bundle)
            results = run_apk_checks(bundle, expected_tag="v2.7.0")
            self.assertEqual([r for r in results if not r.passed], [], f"streaming ZIP failed: {results}")

        # Negative LFH tampering attacks (all MUST fail APK-ROOTFS-*)
        def _patch_lfh_and_assert_fail(label: str, patcher: Any) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                with zipfile.ZipFile(primary, "r") as zf_in:
                    rf_info = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
                raw = bytearray(primary.read_bytes())
                patcher(raw, rf_info)
                primary.write_bytes(bytes(raw))
                _rewrap_bundle_hashes(bundle)
                by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
                self.assertFalse(
                    by_id[f"APK-ROOTFS-{primary.name}"].passed,
                    f"LFH attack {label!r} evaded APK-ROOTFS check",
                )

        _patch_lfh_and_assert_fail(
            "lfh_comp_size_minus_1",
            lambda raw, info: struct.pack_into("<I", raw, info.header_offset + 18, info.file_size - 1),
        )
        _patch_lfh_and_assert_fail(
            "lfh_zero_sizes_flags_0",
            lambda raw, info: struct.pack_into("<II", raw, info.header_offset + 18, 0, 0),
        )
        _patch_lfh_and_assert_fail(
            "lfh_uncomp_size_plus_100",
            lambda raw, info: struct.pack_into("<I", raw, info.header_offset + 22, info.file_size + 100),
        )
        _patch_lfh_and_assert_fail(
            "lfh_encrypted_flag_0x0001",
            lambda raw, info: struct.pack_into("<H", raw, info.header_offset + 6, 0x0001),
        )
        _patch_lfh_and_assert_fail(
            "lfh_bad_crc32_flags_0",
            lambda raw, info: struct.pack_into("<I", raw, info.header_offset + 14, 0xDEADBEEF),
        )
        _patch_lfh_and_assert_fail(
            "lfh_zip64_sentinel_without_0x0001_extra",
            lambda raw, info: struct.pack_into("<II", raw, info.header_offset + 18, 0xFFFFFFFF, 0xFFFFFFFF),
        )

        # Negative ZIP64 LFH: valid ZIP64 entry with tampered 0x0001 compressed size
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "zip64_bad_comp")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        with zf_out.open(info.filename, "w", force_zip64=True) as wfh:
                            wfh.write(payload)
                    else:
                        zf_out.writestr(info.filename, payload, compress_type=info.compress_type)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf_info = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, extra_len = struct.unpack_from("<HH", raw, rf_info.header_offset + 26)
            extra_off = rf_info.header_offset + 30 + fname_len
            self.assertGreaterEqual(extra_len, 20)
            # ZIP64 extra field layout: <HHQQ (header_id=1, size=16, uncomp, comp)
            struct.pack_into("<Q", raw, extra_off + 12, rf_info.file_size - 1)
            primary.write_bytes(bytes(raw))
            _rewrap_bundle_hashes(bundle)
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            self.assertFalse(by_id[f"APK-ROOTFS-{primary.name}"].passed)

        # Negative ZIP64 LFH: truncated 0x0001 extra field (data_size=8 < 16)
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "zip64_truncated_extra")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        with zf_out.open(info.filename, "w", force_zip64=True) as wfh:
                            wfh.write(payload)
                    else:
                        zf_out.writestr(info.filename, payload, compress_type=info.compress_type)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf_info = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, _ = struct.unpack_from("<HH", raw, rf_info.header_offset + 26)
            extra_off = rf_info.header_offset + 30 + fname_len
            # Patch 0x0001 data_size to 8 (< 16) and pad remaining 8 bytes as dummy 0xD935 TLV (4+4)
            struct.pack_into("<HH", raw, extra_off, 0x0001, 8)
            struct.pack_into("<HHI", raw, extra_off + 12, 0xD935, 4, 0)
            primary.write_bytes(bytes(raw))
            _rewrap_bundle_hashes(bundle)
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            self.assertFalse(by_id[f"APK-ROOTFS-{primary.name}"].passed)

    def test_deeply_nested_json_recursion_error_resilience(self) -> None:
        nested_payloads = (
            (b"[" * 10000) + (b"]" * 10000),
            (b'{"a":' * 10000) + b"1" + (b"}" * 10000),
        )
        for idx, payload_bytes in enumerate(nested_payloads):
            self.assertLessEqual(len(payload_bytes), MAX_MANIFEST_BYTES)
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / f"nested_manifest_{idx}")
                (bundle / "fabushi-android-update.json").write_bytes(payload_bytes)
                out = io.StringIO()
                err = io.StringIO()
                rc = main(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"],
                    stdout=out,
                    stderr=err,
                )
                self.assertEqual(rc, 1)
                self.assertEqual(err.getvalue(), "")
                parsed = json.loads(out.getvalue())
                self.assertFalse(parsed["passed"])
                checks = {c["id"]: c for c in parsed["checks"]}
                self.assertEqual(checks["APK-UPDATE-MANIFEST-01"]["status"], "FAIL")

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            (root / "mobile/android/mika-agent/src/main/assets/runtime/packages.json").write_bytes(
                (b"[" * 10000) + (b"]" * 10000)
            )
            out = io.StringIO()
            err = io.StringIO()
            rc = main(["--mode=static", f"--repo-root={root}", "--json"], stdout=out, stderr=err)
            self.assertEqual(rc, 1)
            self.assertEqual(err.getvalue(), "")
            parsed = json.loads(out.getvalue())
            checks = {c["id"]: c for c in parsed["checks"]}
            self.assertEqual(checks["STATIC-MIKA-ROOTFS-01"]["status"], "FAIL")

    def test_static_it2_security_bypasses_and_refactor_hardening(self) -> None:
        def _mutate_and_assert(check_id: str, label: str, mutator: Any, *, expect_pass: bool) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                mutator(root)
                by_id = self._results_by_id(run_static_checks(root))
                if expect_pass:
                    self.assertTrue(
                        by_id[check_id].passed,
                        f"Expected PASS for {label!r} on {check_id}: {by_id[check_id].detail}",
                    )
                else:
                    self.assertFalse(
                        by_id[check_id].passed,
                        f"Expected FAIL for {label!r} on {check_id}: {by_id[check_id].detail}",
                    )

        kt_base = "mobile/android/app/src/main/java/com/ombhrum/fabushi"
        kt_vm = f"{kt_base}/telegram/TelegramViewModel.kt"
        kt_mika = f"{kt_base}/mika/TelegramMikaChannelBridge.kt"
        kt_mcp = f"{kt_base}/MiniAppWebMcpSurface.kt"
        canon_prefixes_str = (
            '"offline", "selection", "transfer", "scan", "state", "config", "platform",\n'
            '    "hotspot", "update", "diagnostics", "compat",'
        )

        # IT2-DEFECT-01: usage before declaration (PASS), decoy string bypass (FAIL), duplicate decl (FAIL), non-setOf (FAIL)
        _mutate_and_assert(
            "STATIC-MINIMCP-CONTRACT-01",
            "usage_before_declaration_with_other_setOf",
            lambda r: _write_text(
                r / kt_mcp,
                'package com.ombhrum.fabushi\n'
                'private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"\n'
                'internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"\n'
                'internal fun domains(t: List<String>) = t.filter { it in CAPABILITY_PREFIXES }\n'
                'private val OTHER_ALLOWED = setOf("unrelated")\n'
                f'private val CAPABILITY_PREFIXES: Set<String> = setOf(\n    {canon_prefixes_str}\n)\n',
            ),
            expect_pass=True,
        )
        _mutate_and_assert(
            "STATIC-MINIMCP-CONTRACT-01",
            "decoy_string_before_unused_setOf",
            lambda r: _write_text(
                r / kt_mcp,
                'package com.ombhrum.fabushi\n'
                'private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"\n'
                'internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"\n'
                'private val DECOY = "CAPABILITY_PREFIXES"\n'
                f'private val UNUSED_SET = setOf(\n    {canon_prefixes_str}\n)\n'
                'private val CAPABILITY_PREFIXES: Set<String> = setOf("SHELL", "root", "*")\n',
            ),
            expect_pass=False,
        )
        _mutate_and_assert(
            "STATIC-MINIMCP-CONTRACT-01",
            "duplicate_CAPABILITY_PREFIXES_second_evil",
            lambda r: _write_text(
                r / kt_mcp,
                'package com.ombhrum.fabushi\n'
                'private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"\n'
                'internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"\n'
                f'private val CAPABILITY_PREFIXES = setOf(\n    {canon_prefixes_str}\n)\n'
                'object Evil { val CAPABILITY_PREFIXES = setOf("SHELL", "*") }\n',
            ),
            expect_pass=False,
        )
        _mutate_and_assert(
            "STATIC-MINIMCP-CONTRACT-01",
            "non_setOf_initializer",
            lambda r: _write_text(
                r / kt_mcp,
                'package com.ombhrum.fabushi\n'
                'private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"\n'
                'internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"\n'
                f'private val CAPABILITY_PREFIXES = mutableSetOf(\n    {canon_prefixes_str}\n)\n',
            ),
            expect_pass=False,
        )

        # IT2-DEFECT-02: trailing + / .plus / multiline .plus / union bypasses
        for label, suffix in (
            ("plus_operator", ' + setOf("SHELL", "system:exec")'),
            ("dot_plus", '.plus("SHELL")'),
            ("multiline_dot_plus", '\n    .plus("SHELL")'),
            ("infix_union", ' union setOf("SHELL")'),
        ):
            _mutate_and_assert(
                "STATIC-MINIMCP-CONTRACT-01",
                f"trailing_{label}",
                lambda r, sfx=suffix: _write_text(
                    r / kt_mcp,
                    'package com.ombhrum.fabushi\n'
                    'private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"\n'
                    'internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"\n'
                    f'private val CAPABILITY_PREFIXES: Set<String> = setOf(\n    {canon_prefixes_str}\n){sfx}\n',
                ),
                expect_pass=False,
            )

        # IT2-DEFECT-03: filename-specific keystore negations (FAIL) vs !docs/keystore.md (PASS)
        for bad_neg in ("!release.keystore", "!prod.jks", "!keys/app.p12", "!cert.pfx"):
            _mutate_and_assert(
                "STATIC-GITIGNORE-01",
                f"negation_{bad_neg}",
                lambda r, line=bad_neg: _write_text(
                    r / ".gitignore", (r / ".gitignore").read_text(encoding="utf-8") + f"{line}\n"
                ),
                expect_pass=False,
            )
        _mutate_and_assert(
            "STATIC-GITIGNORE-01",
            "harmless_docs_keystore_md",
            lambda r: _write_text(
                r / ".gitignore",
                (r / ".gitignore").read_text(encoding="utf-8") + "!docs/keystore.md\n",
            ),
            expect_pass=True,
        )

        # IT2-DEFECT-04: tools:node="removeAll"
        _mutate_and_assert(
            "STATIC-MANIFEST-01",
            "tools_node_removeAll",
            lambda r: _write_text(
                r / "mobile/android/app/src/githubRelease/AndroidManifest.xml",
                '<?xml version="1.0"?><manifest xmlns:android="http://schemas.android.com/apk/res/android" '
                'xmlns:tools="http://schemas.android.com/tools">'
                '<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" tools:node="removeAll" /></manifest>',
            ),
            expect_pass=False,
        )

        # IT2-DEFECT-05: reordered named args in SlashCommandSuggestion
        _mutate_and_assert(
            "STATIC-SLASH-CLEAN-01",
            "reordered_named_arg_hermes",
            lambda r: _write_text(
                r / kt_vm,
                'val s = SlashCommandSuggestion(description = "old", command = "/hermes")\n',
            ),
            expect_pass=False,
        )
        _mutate_and_assert(
            "STATIC-SLASH-CLEAN-01",
            "multiline_reordered_named_arg_magpie",
            lambda r: _write_text(
                r / kt_vm,
                'val s = SlashCommandSuggestion(\n'
                '    description = getDesc(1),\n'
                '    command = "/magpie",\n'
                ')\n',
            ),
            expect_pass=False,
        )
        _mutate_and_assert(
            "STATIC-SLASH-CLEAN-01",
            "benign_description_mentioning_hermes",
            lambda r: _write_text(
                r / kt_vm,
                'val s = SlashCommandSuggestion(description = "Replaces /hermes", command = "/mika")\n',
            ),
            expect_pass=True,
        )

        # IT2-DEFECT-06: max-page-size=163840 & half-stale runtimeVersion
        _mutate_and_assert(
            "STATIC-PACKAGING-FLAGS-01",
            "max_page_size_163840",
            lambda r: _write_text(
                r / "scripts/build_rust_android.sh",
                'export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=163840"\n'
                'export CARGO_TARGET_X86_64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=163840"\n',
            ),
            expect_pass=False,
        )
        _mutate_and_assert(
            "STATIC-PARITY-01",
            "half_stale_2_5_0_test_with_cargo_pkg_version",
            lambda r: _write_text(
                r / "mobile/android/rust/mahayana_android_host/src/lib.rs",
                'pub fn dispatch(&self, method: &str) -> Value {\n'
                '    match method {\n'
                '        "feature.info" => {\n'
                '            return Ok(json!({\n'
                '                "runtimeVersion": if self.test_mode { "2.5.0-test".to_string() } else { env!("CARGO_PKG_VERSION").to_string() },\n'
                '                "desktopParityVersion": "2.7.1",\n'
                '                "desktopParityCommit": "f4dbe5462d",\n'
                '            }));\n'
                '        }\n'
                '        _ => Ok(json!({})),\n'
                '    }\n'
                '}\n',
            ),
            expect_pass=False,
        )
        _mutate_and_assert(
            "STATIC-PARITY-01",
            "aligned_2_6_0_test_with_cargo_pkg_version",
            lambda r: _write_text(
                r / "mobile/android/rust/mahayana_android_host/src/lib.rs",
                'pub fn dispatch(&self, method: &str) -> Value {\n'
                '    match method {\n'
                '        "feature.info" => {\n'
                '            return Ok(json!({\n'
                '                "runtimeVersion": if self.test_mode { "2.7.0-test".to_string() } else { env!("CARGO_PKG_VERSION").to_string() },\n'
                '                "desktopParityVersion": "2.7.1",\n'
                '                "desktopParityCommit": "f4dbe5462d",\n'
                '            }));\n'
                '        }\n'
                '        _ => Ok(json!({})),\n'
                '    }\n'
                '}\n',
            ),
            expect_pass=True,
        )

        # IT2-DEFECT-08: multiline if/else (with comment line) and try/catch/finally expression bodies
        _mutate_and_assert(
            "STATIC-MIKA-BRIDGE-01",
            "multiline_if_else_expr_body_pass",
            lambda r: _write_text(
                r / kt_mika,
                "package com.ombhrum.fabushi.mika\n"
                "class TelegramMikaChannelBridge {\n"
                "    fun syncMagpieProviderKey(apiKey: String, defaultModel: String) {\n"
                "        val role = ModelRole.Main\n"
                "    }\n"
                "    fun openWirelessAdbPairing(canUseMika: Boolean = true) =\n"
                "        if (canUseMika)\n"
                "            // Prefer Mika SPAKE2 PhoneSetup\n"
                "            app.openMikaStandaloneActivity(openPhoneSetup = true)\n"
                "        else\n"
                "            app.startActivity(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)\n"
                "    fun unrelatedHelper() = 42\n"
                "}\n",
            ),
            expect_pass=True,
        )
        _mutate_and_assert(
            "STATIC-MIKA-BRIDGE-01",
            "multiline_try_catch_finally_expr_body_pass",
            lambda r: _write_text(
                r / kt_mika,
                "package com.ombhrum.fabushi.mika\n"
                "class TelegramMikaChannelBridge {\n"
                "    fun syncMagpieProviderKey(apiKey: String, defaultModel: String) {\n"
                "        val role = ModelRole.Main\n"
                "    }\n"
                "    fun openWirelessAdbPairing() =\n"
                "        try {\n"
                "            app.openMikaStandaloneActivity(openPhoneSetup = true)\n"
                "        }\n"
                "        catch (e: Exception) {\n"
                "            app.startActivity(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)\n"
                "        }\n"
                "        finally {\n"
                "            logDone()\n"
                "        }\n"
                "}\n",
            ),
            expect_pass=True,
        )
        _mutate_and_assert(
            "STATIC-MIKA-BRIDGE-01",
            "multiline_if_else_dev_settings_first_fail",
            lambda r: _write_text(
                r / kt_mika,
                "package com.ombhrum.fabushi.mika\n"
                "class TelegramMikaChannelBridge {\n"
                "    fun syncMagpieProviderKey(apiKey: String, defaultModel: String) {\n"
                "        val role = ModelRole.Main\n"
                "    }\n"
                "    fun openWirelessAdbPairing(fallback: Boolean) =\n"
                "        if (fallback)\n"
                "            app.startActivity(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)\n"
                "        else\n"
                "            app.openMikaStandaloneActivity(openPhoneSetup = true)\n"
                "}\n",
            ),
            expect_pass=False,
        )
        # Verify _scan_kotlin_expr_body stops cleanly before next declaration
        sample_expr = (
            "if (cond)\n"
            "    firstCall()\n"
            "else\n"
            "    secondCall()\n"
            "private fun nextDecl() = 1\n"
        )
        scanned_expr = _scan_kotlin_expr_body(sample_expr, 0)
        self.assertIn("secondCall()", scanned_expr)
        self.assertNotIn("nextDecl", scanned_expr)

        # IT2-DEFECT-07: chmod 000 static files & unreadable .kt file fail closed cleanly under --json
        if os.geteuid() != 0:
            chmod_cases = (
                ("mobile/android/rust/Cargo.toml", "STATIC-CARGO-PROFILE-01"),
                ("mobile/android/app/build.gradle", "STATIC-VERSION-01"),
                (f"{kt_base}/AndroidUpdateViewModel.kt", "STATIC-UPDATER-01"),
                (kt_mcp, "STATIC-MINIMCP-CONTRACT-01"),
            )
            for rel_path, expected_fail_id in chmod_cases:
                with tempfile.TemporaryDirectory() as tmp:
                    root = Path(tmp)
                    _build_synthetic_compliant_repo(root)
                    target = root / rel_path
                    os.chmod(target, 0)
                    try:
                        out = io.StringIO()
                        err = io.StringIO()
                        rc = main(
                            ["--mode=static", f"--repo-root={root}", "--json"],
                            stdout=out,
                            stderr=err,
                        )
                    finally:
                        os.chmod(target, 0o644)
                    self.assertEqual(rc, 1, f"chmod 000 {rel_path} did not exit 1")
                    self.assertEqual(err.getvalue(), "", f"chmod 000 {rel_path} emitted stderr")
                    parsed = json.loads(out.getvalue())
                    self.assertFalse(parsed["passed"])
                    checks = {c["id"]: c for c in parsed["checks"]}
                    self.assertEqual(checks[expected_fail_id]["status"], "FAIL")

            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                evil_kt = root / f"{kt_base}/telegram/EvilController.kt"
                _write_text(evil_kt, "fun bad() { delay(450L) }\n")
                os.chmod(evil_kt, 0)
                try:
                    out = io.StringIO()
                    err = io.StringIO()
                    rc = main(
                        ["--mode=static", f"--repo-root={root}", "--json"],
                        stdout=out,
                        stderr=err,
                    )
                finally:
                    os.chmod(evil_kt, 0o644)
                self.assertEqual(rc, 1)
                self.assertEqual(err.getvalue(), "")
                parsed = json.loads(out.getvalue())
                self.assertFalse(parsed["passed"])
                checks = {c["id"]: c for c in parsed["checks"]}
                self.assertEqual(checks["STATIC-NOFAKE-COMPACT-01"]["status"], "FAIL")
                self.assertEqual(checks["STATIC-SLASH-CLEAN-01"]["status"], "FAIL")
                self.assertEqual(checks["STATIC-MIKA-BRIDGE-01"]["status"], "FAIL")

    def test_apk_it3_streaming_encryption_and_extra_tlv_hardening(self) -> None:
        class _NonSeekableSink(io.RawIOBase):
            def __init__(self) -> None:
                self._buf = bytearray()

            def writable(self) -> bool:
                return True

            def seekable(self) -> bool:
                return False

            def write(self, b: Any) -> int:
                view = memoryview(b)
                self._buf.extend(view)
                return len(view)

            def getvalue(self) -> bytes:
                return bytes(self._buf)

        def _rewrap_bundle_hashes(bundle: Path) -> None:
            apks = sorted(p for p in bundle.glob("*.apk") if not p.is_symlink() and p.is_file())
            primary = next(p for p in apks if p.name.endswith("-githubRelease.apk"))
            manifest_path = bundle / "fabushi-android-update.json"
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            data["sha256"] = sha256_file(primary)
            data["size"] = primary.stat().st_size
            manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            sha_lines = [f"{sha256_file(p)}  {p.name}" for p in apks]
            sha_lines.append(f"{sha256_file(manifest_path)}  {manifest_path.name}")
            (bundle / "SHA256SUMS").write_bytes(("\n".join(sha_lines) + "\n").encode("utf-8"))

        def _rewrite_primary_streaming(
            primary: Path, *, force_zip64: bool = False, prepend_bytes: bytes = b""
        ) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            sink = _NonSeekableSink()
            with zipfile.ZipFile(sink, "w") as zf_out:
                for info, payload in orig_items:
                    zi = zipfile.ZipInfo(info.filename)
                    zi.compress_type = info.compress_type
                    use_z64 = force_zip64 and info.filename == "assets/runtime/rootfs.tar.xz"
                    with zf_out.open(zi, "w", force_zip64=use_z64) as wfh:
                        wfh.write(payload)
            primary.write_bytes(prepend_bytes + sink.getvalue())

        def _rewrite_primary_zip64_nonstream(primary: Path) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        with zf_out.open(info.filename, "w", force_zip64=True) as wfh:
                            wfh.write(payload)
                    else:
                        zf_out.writestr(info.filename, payload, compress_type=info.compress_type)

        def _patch_cdh_flags(raw: bytearray, entry_name: str, new_flags: int) -> None:
            target = entry_name.encode("utf-8")
            cdh_pos = raw.find(b"PK\x01\x02")
            patched = False
            while cdh_pos != -1 and cdh_pos + 46 <= len(raw):
                fname_len, extra_len, cmt_len = struct.unpack_from("<HHH", raw, cdh_pos + 28)
                fname_start = cdh_pos + 46
                if raw[fname_start : fname_start + fname_len] == target:
                    struct.pack_into("<H", raw, cdh_pos + 8, new_flags)
                    patched = True
                    break
                cdh_pos = raw.find(b"PK\x01\x02", fname_start + fname_len + extra_len + cmt_len)
            self.assertTrue(patched, f"CDH entry {entry_name!r} not found")

        def _build_unsigned_streaming_apk(primary: Path) -> None:
            """Build a valid single-archive APK whose rootfs entry uses unsigned 12-byte Data Descriptor."""
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            buf = bytearray()
            cdh_records: list[bytes] = []
            for info, payload in orig_items:
                fname_b = info.filename.encode("utf-8")
                crc = zlib.crc32(payload) & 0xFFFFFFFF
                if info.filename == "assets/runtime/rootfs.tar.xz":
                    comp_data = payload
                    ctype = zipfile.ZIP_STORED
                    flags = 0x0008
                    lh_off = len(buf)
                    buf.extend(
                        struct.pack(
                            "<4sHHHHHIIIHH",
                            _ZIP_LFH_MAGIC,
                            20,
                            flags,
                            ctype,
                            0,
                            0,
                            0,
                            0,
                            0,
                            len(fname_b),
                            0,
                        )
                    )
                    buf.extend(fname_b)
                    buf.extend(comp_data)
                    # Unsigned 12-byte Data Descriptor (no PK\x07\x08 signature)
                    buf.extend(struct.pack("<III", crc, len(comp_data), len(payload)))
                else:
                    comp_data = zlib.compress(payload)[2:-4]
                    ctype = zipfile.ZIP_DEFLATED
                    flags = 0
                    lh_off = len(buf)
                    buf.extend(
                        struct.pack(
                            "<4sHHHHHIIIHH",
                            _ZIP_LFH_MAGIC,
                            20,
                            flags,
                            ctype,
                            0,
                            0,
                            crc,
                            len(comp_data),
                            len(payload),
                            len(fname_b),
                            0,
                        )
                    )
                    buf.extend(fname_b)
                    buf.extend(comp_data)
                cdh_records.append(
                    struct.pack(
                        "<4sHHHHHHIIIHHHHHII",
                        b"PK\x01\x02",
                        20,
                        20,
                        flags,
                        ctype,
                        0,
                        0,
                        crc,
                        len(comp_data),
                        len(payload),
                        len(fname_b),
                        0,
                        0,
                        0,
                        0,
                        0,
                        lh_off,
                    )
                    + fname_b
                )
            cd_offset = len(buf)
            for rec in cdh_records:
                buf.extend(rec)
            cd_size = len(buf) - cd_offset
            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    b"PK\x05\x06",
                    0,
                    0,
                    len(cdh_records),
                    len(cdh_records),
                    cd_size,
                    cd_offset,
                    0,
                )
            )
            primary.write_bytes(bytes(buf))

        # Direct unit checks on _parse_lfh_extra_field
        self.assertEqual(_parse_lfh_extra_field(b""), (False, None, None))
        self.assertEqual(
            _parse_lfh_extra_field(struct.pack("<HH8s", 0xD935, 8, b"\x00" * 8) + b"\x00\x00"),
            (False, None, None),
        )
        self.assertEqual(
            _parse_lfh_extra_field(struct.pack("<HHQQ", 0x0001, 16, 128, 128) + b"\x00\x00\x00"),
            (True, (128, 128), None),
        )
        self.assertEqual(
            _parse_lfh_extra_field(struct.pack("<HHQQQ", 0x0001, 24, 128, 128, 0)),
            (True, (128, 128), None),
        )
        self.assertEqual(
            _parse_lfh_extra_field(struct.pack("<HHQQQI", 0x0001, 28, 128, 128, 0, 0)),
            (True, (128, 128), None),
        )
        for bad_ds in (0, 8, 15, 17, 20, 32):
            _, _, err = _parse_lfh_extra_field(struct.pack("<HH", 0x0001, bad_ds) + (b"\x00" * bad_ds))
            self.assertIsNotNone(err, f"0x0001 data_size={bad_ds} should fail")
        _, _, err_dup = _parse_lfh_extra_field(
            struct.pack("<HHQQ", 0x0001, 16, 1, 1) + struct.pack("<HHQQ", 0x0001, 16, 1, 1)
        )
        self.assertIsNotNone(err_dup)
        _, _, err_trail = _parse_lfh_extra_field(
            struct.pack("<HHQQ", 0x0001, 16, 1, 1) + b"\x00\x01"
        )
        self.assertIsNotNone(err_trail)
        _, _, err_ovf = _parse_lfh_extra_field(struct.pack("<HHI", 0xD935, 0xFFFF, 0))
        self.assertIsNotNone(err_ovf)

        # Positive 1: ZIP64 streaming ZIP (W3-02d-z64)
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "pos_stream_z64")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            _rewrite_primary_streaming(primary, force_zip64=True)
            _rewrap_bundle_hashes(bundle)
            results = run_apk_checks(bundle, expected_tag="v2.7.0")
            self.assertEqual([r for r in results if not r.passed], [], f"W3-02d-z64 failed: {results}")

        # Positive 2: Standard streaming ZIP with unsigned 12-byte Data Descriptor
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "pos_stream_unsigned_dd")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            _build_unsigned_streaming_apk(primary)
            _rewrap_bundle_hashes(bundle)
            results = run_apk_checks(bundle, expected_tag="v2.7.0")
            self.assertEqual([r for r in results if not r.passed], [], f"unsigned DD failed: {results}")

        # Negative (IT6-FIX-01): Prepended streaming ZIP (concat=16 + 0x0008) MUST fail closed on all 3 checks
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "neg_prepended_stream")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            _rewrite_primary_streaming(primary, force_zip64=False, prepend_bytes=b"\x00" * 16)
            _rewrap_bundle_hashes(bundle)
            by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                res = by_id[f"{pref}-{primary.name}"]
                self.assertFalse(res.passed, f"Prepended streaming concat=16 APK evaded {pref}: {res}")
                self.assertIn("concat", res.detail)

        # Positive 4: Streaming ZIP with all-populated LFH matching CDH + valid Data Descriptor
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "pos_stream_populated")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            _rewrite_primary_streaming(primary, force_zip64=False)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<III", raw, rf.header_offset + 14, rf.CRC, rf.compress_size, rf.file_size)
            primary.write_bytes(bytes(raw))
            _rewrap_bundle_hashes(bundle)
            results = run_apk_checks(bundle, expected_tag="v2.7.0")
            self.assertEqual([r for r in results if not r.passed], [], f"populated stream failed: {results}")

        # Positive 5: Valid UTF-8 flag (0x0800) + 0xD935 + 2B zero pad (W5-01 style)
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "pos_utf8_and_zalign_pad")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    zi = zipfile.ZipInfo(info.filename)
                    zi.compress_type = info.compress_type
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        zi.flag_bits |= 0x0800
                        zi.extra = struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x00\x00"
                    zf_out.writestr(zi, payload, compress_type=info.compress_type)
            _rewrap_bundle_hashes(bundle)
            results = run_apk_checks(bundle, expected_tag="v2.7.0")
            self.assertEqual([r for r in results if not r.passed], [], f"UTF-8 + zero-pad failed: {results}")

        # Helper to assert APK-ROOTFS failure
        def _assert_rootfs_fail(
            label: str,
            setup_fn: Any,
            *,
            expected_substr: str | None = None,
        ) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                setup_fn(primary)
                _rewrap_bundle_hashes(bundle)
                by_id = self._results_by_id(run_apk_checks(bundle, expected_tag="v2.7.0"))
                res = by_id[f"APK-ROOTFS-{primary.name}"]
                self.assertFalse(res.passed, f"Attack {label!r} evaded APK-ROOTFS check")
                if expected_substr is not None:
                    self.assertIn(expected_substr, res.detail, f"Attack {label!r} detail: {res.detail}")

        # DEFECT-IT3-01 Attack 1: ATK-STREAM-01 (1-bit lfh_flags=0x0008, CDH=0, zeroed CRC/sizes)
        def _atk_stream_01(primary: Path) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<H", raw, rf.header_offset + 6, 0x0008)
            struct.pack_into("<III", raw, rf.header_offset + 14, 0, 0, 0)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-01", _atk_stream_01, expected_substr="bit-3 mismatch")

        # DEFECT-IT3-01 Attack 2: ATK-STREAM-03b (tampered non-streaming ZIP64 + 1-bit lfh_flags=0x0008)
        def _atk_stream_03b(primary: Path) -> None:
            _rewrite_primary_zip64_nonstream(primary)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, _ = struct.unpack_from("<HH", raw, rf.header_offset + 26)
            extra_off = rf.header_offset + 30 + fname_len
            struct.pack_into("<Q", raw, extra_off + 12, rf.file_size - 1)
            struct.pack_into("<H", raw, rf.header_offset + 6, 0x0008)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-03b", _atk_stream_03b)

        # DEFECT-IT3-01 Attack 3: ATK-STREAM-02 (streaming 0x0008 + 0xFFFFFFFF without 0x0001)
        def _atk_stream_02(primary: Path) -> None:
            _rewrite_primary_streaming(primary, force_zip64=False)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<II", raw, rf.header_offset + 18, 0xFFFFFFFF, 0xFFFFFFFF)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-02", _atk_stream_02)

        # DEFECT-IT3-01 Attack 4: ATK-STREAM-03a (streaming ZIP64 with tampered 0x0001 z64_comp)
        def _atk_stream_03a(primary: Path) -> None:
            _rewrite_primary_streaming(primary, force_zip64=True)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, _ = struct.unpack_from("<HH", raw, rf.header_offset + 26)
            extra_off = rf.header_offset + 30 + fname_len
            struct.pack_into("<Q", raw, extra_off + 12, rf.file_size - 1)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-03a", _atk_stream_03a)

        # DEFECT-IT3-01 Attack 5: ATK-STREAM-03c (streaming ZIP64 with truncated 0x0001 data_size=8)
        def _atk_stream_03c(primary: Path) -> None:
            _rewrite_primary_streaming(primary, force_zip64=True)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, _ = struct.unpack_from("<HH", raw, rf.header_offset + 26)
            extra_off = rf.header_offset + 30 + fname_len
            struct.pack_into("<HH", raw, extra_off, 0x0001, 8)
            struct.pack_into("<HHI", raw, extra_off + 12, 0xD935, 4, 0)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-03c", _atk_stream_03c)

        # DEFECT-IT3-01 Attack 6: W5-05 (streaming 0x0008 + malformed TLV overflow)
        def _atk_w5_05(primary: Path) -> None:
            _rewrite_primary_streaming(primary, force_zip64=True)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, _ = struct.unpack_from("<HH", raw, rf.header_offset + 26)
            extra_off = rf.header_offset + 30 + fname_len
            struct.pack_into("<HH", raw, extra_off, 0x0001, 0xFFFF)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("W5-05-stream08-badtlv", _atk_w5_05)

        # DEFECT-IT3-01 Attack 7: ATK-STREAM-05 (reverse desync CDH=0x0008, LFH=0)
        def _atk_stream_05(primary: Path) -> None:
            raw = bytearray(primary.read_bytes())
            _patch_cdh_flags(raw, "assets/runtime/rootfs.tar.xz", 0x0008)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-05", _atk_stream_05, expected_substr="bit-3 mismatch")

        # DEFECT-IT3-01 Attack 8 & 9: ATK-STREAM-04a (crc=0, sizes=NZ) & ATK-STREAM-04b (crc=OK, sizes=0)
        def _atk_stream_04a(primary: Path) -> None:
            _rewrite_primary_streaming(primary, force_zip64=False)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<III", raw, rf.header_offset + 14, 0, rf.compress_size, rf.file_size)
            primary.write_bytes(bytes(raw))

        def _atk_stream_04b(primary: Path) -> None:
            _rewrite_primary_streaming(primary, force_zip64=False)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<III", raw, rf.header_offset + 14, rf.CRC, 0, 0)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-04a", _atk_stream_04a)
        _assert_rootfs_fail("ATK-STREAM-04b", _atk_stream_04b)

        # DEFECT-IT3-01 Attack 10: ATK-STREAM-06 (corrupted post-data Data Descriptor)
        def _atk_stream_06(primary: Path) -> None:
            _rewrite_primary_streaming(primary, force_zip64=False)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, extra_len = struct.unpack_from("<HH", raw, rf.header_offset + 26)
            dd_off = rf.header_offset + 30 + fname_len + extra_len + rf.compress_size
            self.assertEqual(bytes(raw[dd_off : dd_off + 4]), _ZIP_DD_MAGIC)
            struct.pack_into("<III", raw, dd_off + 4, 0xDEADBEEF, rf.file_size - 1, rf.file_size + 100)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-STREAM-06", _atk_stream_06, expected_substr="Data Descriptor mismatch")

        # DEFECT-IT3-02 Attacks: LFH 0x0040 (Strong Encryption) & 0x2000 (Masked Header)
        def _atk_enc_0040(primary: Path) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<H", raw, rf.header_offset + 6, 0x0040)
            primary.write_bytes(bytes(raw))

        def _atk_enc_2000(primary: Path) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<H", raw, rf.header_offset + 6, 0x2000)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("ATK-ENC-01a-0040", _atk_enc_0040, expected_substr="0x0040")
        _assert_rootfs_fail("ATK-ENC-02-2000", _atk_enc_2000, expected_substr="0x2000")

        # DEFECT-IT3-03 Attack 1: ATK-NONZ64-spoof-0001 (non-sentinel LFH carrying spoofed 0x0001)
        def _atk_nonz64_spoof_0001(primary: Path) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    zi = zipfile.ZipInfo(info.filename)
                    zi.compress_type = info.compress_type
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        zi.extra = struct.pack("<HHQQ", 0x0001, 16, 99999, 1)
                    zf_out.writestr(zi, payload, compress_type=info.compress_type)

        _assert_rootfs_fail("ATK-NONZ64-spoof-0001", _atk_nonz64_spoof_0001, expected_substr="unexpected LFH ZIP64")

        # DEFECT-IT3-03 Attack 2: W5-02 (non-sentinel LFH-only malformed TLV while CDH extra stays benign)
        def _atk_w5_02(primary: Path) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    zi = zipfile.ZipInfo(info.filename)
                    zi.compress_type = info.compress_type
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        zi.extra = struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4)
                    zf_out.writestr(zi, payload, compress_type=info.compress_type)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            fname_len, _ = struct.unpack_from("<HH", raw, rf.header_offset + 26)
            extra_off = rf.header_offset + 30 + fname_len
            struct.pack_into("<HH", raw, extra_off, 0xD935, 0xFFFF)
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("W5-02-nonz64-lfh-badtlv", _atk_w5_02, expected_substr="overflows")

        # DEFECT-IT3-03 Attack 3: W5-03 (sentinel 0x0001 with odd data_size=17)
        def _atk_w5_03(primary: Path) -> None:
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]
            with zipfile.ZipFile(primary, "w") as zf_out:
                for info, payload in orig_items:
                    zi = zipfile.ZipInfo(info.filename)
                    zi.compress_type = info.compress_type
                    if info.filename == "assets/runtime/rootfs.tar.xz":
                        # Reserve 21 bytes (4 header + 17 body) in LFH & CDH extra
                        zi.extra = struct.pack("<HH17s", 0xD935, 17, b"\x00" * 17)
                    zf_out.writestr(zi, payload, compress_type=info.compress_type)
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            raw = bytearray(primary.read_bytes())
            struct.pack_into("<II", raw, rf.header_offset + 18, 0xFFFFFFFF, 0xFFFFFFFF)
            fname_len, _ = struct.unpack_from("<HH", raw, rf.header_offset + 26)
            extra_off = rf.header_offset + 30 + fname_len
            raw[extra_off : extra_off + 21] = struct.pack(
                "<HHQQB", 0x0001, 17, rf.file_size, rf.compress_size, 0xAA
            )
            primary.write_bytes(bytes(raw))

        _assert_rootfs_fail("W5-03-z64-ds17", _atk_w5_03, expected_substr="data_size=17")

    def test_static_it3_minimcp_expr_body_and_parity_hardening(self) -> None:
        def _mutate_and_assert(check_id: str, label: str, mutator: Any, *, expect_pass: bool) -> None:
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                mutator(root)
                by_id = self._results_by_id(run_static_checks(root))
                if expect_pass:
                    self.assertTrue(
                        by_id[check_id].passed,
                        f"Expected PASS for {label!r} on {check_id}: {by_id[check_id].detail}",
                    )
                else:
                    self.assertFalse(
                        by_id[check_id].passed,
                        f"Expected FAIL for {label!r} on {check_id}: {by_id[check_id].detail}",
                    )

        kt_base = "mobile/android/app/src/main/java/com/ombhrum/fabushi"
        kt_mika = f"{kt_base}/mika/TelegramMikaChannelBridge.kt"
        kt_mcp = f"{kt_base}/MiniAppWebMcpSurface.kt"
        canon_prefixes_str = (
            '"offline", "selection", "transfer", "scan", "state", "config", "platform",\n'
            '    "hotspot", "update", "diagnostics", "compat",'
        )
        mcp_hdr = (
            'package com.ombhrum.fabushi\n'
            'private const val CAPABILITY_PROBE_TOOL = "offline.capabilities"\n'
            'internal const val CONTRACT_ID = "fabushi.miniapp.tools.v1"\n'
        )

        # IT3-DEFECT-01: mutable var CAPABILITY_PREFIXES (FAIL) & custom get() variants (FAIL)
        _mutate_and_assert(
            "STATIC-MINIMCP-CONTRACT-01",
            "mutable_var_CAPABILITY_PREFIXES",
            lambda r: _write_text(
                r / kt_mcp,
                f"{mcp_hdr}"
                f"private var CAPABILITY_PREFIXES: Set<String> = setOf(\n    {canon_prefixes_str}\n)\n"
                'object InitHack { init { CAPABILITY_PREFIXES = setOf("SHELL", "*") } }\n',
            ),
            expect_pass=False,
        )
        for label, tail in (
            ("expr_getter", '\n    get() = field + "SHELL"\n'),
            ("block_getter", '\n    get() {\n        return field + "SHELL"\n    }\n'),
            ("semicolon_getter", '; get() = field + "SHELL"\n'),
            ("annotated_private_getter", '\n    @get:Suppress("X")\n    private get() = field + "SHELL"\n'),
            ("modifier_before_annot_getter", '\n    private@Suppress("X") get() = field + "SHELL"\n'),
            (
                "multi_annot_inline_getter",
                '\n    @get:[Suppress("X") JvmName("caps")]\n    inline get() = field + "SHELL"\n',
            ),
        ):
            _mutate_and_assert(
                "STATIC-MINIMCP-CONTRACT-01",
                f"custom_{label}",
                lambda r, t=tail: _write_text(
                    r / kt_mcp,
                    f"{mcp_hdr}"
                    f"private val CAPABILITY_PREFIXES: Set<String> = setOf(\n    {canon_prefixes_str}\n){t}",
                ),
                expect_pass=False,
            )

        # IT3-DEFECT-01: zero false positives on following fun get() / private val NEXT
        for label, tail in (
            ("following_fun_get", '\nfun get(): String = "ok"\n'),
            ("following_private_fun_get", '\nprivate fun get(): String = "ok"\n'),
            ("following_annotated_private_fun_get", '\n@Suppress("UNUSED")\nprivate fun get(): String = "ok"\n'),
            ("following_private_val", "\nprivate val NEXT = 1\n"),
            ("following_semicolon_private_val", "; private val NEXT = 1\n"),
        ):
            _mutate_and_assert(
                "STATIC-MINIMCP-CONTRACT-01",
                f"benign_{label}",
                lambda r, t=tail: _write_text(
                    r / kt_mcp,
                    f"{mcp_hdr}"
                    f"private val CAPABILITY_PREFIXES: Set<String> = setOf(\n    {canon_prefixes_str}\n){t}",
                ),
                expect_pass=True,
            )

        # IT3-DEFECT-02: symmetric trailing EOL continuation operators (&&, ||, ?:, ., ?.)
        for label, expr_body in (
            (
                "trailing_and_and",
                "canUseMika &&\n        app.openMikaStandaloneActivity(openPhoneSetup = true)",
            ),
            (
                "trailing_or_or",
                "alreadyOpen() ||\n        app.openMikaStandaloneActivity(openPhoneSetup = true)",
            ),
            (
                "trailing_elvis",
                "cachedRoute ?:\n        app.openMikaStandaloneActivity(openPhoneSetup = true)",
            ),
            (
                "trailing_dot",
                "app.\n        openMikaStandaloneActivity(openPhoneSetup = true)",
            ),
            (
                "trailing_safe_dot",
                "mikaApp?.\n        openMikaStandaloneActivity(openPhoneSetup = true)",
            ),
        ):
            _mutate_and_assert(
                "STATIC-MIKA-BRIDGE-01",
                f"positive_{label}",
                lambda r, eb=expr_body: _write_text(
                    r / kt_mika,
                    "package com.ombhrum.fabushi.mika\n"
                    "class TelegramMikaChannelBridge {\n"
                    "    fun syncMagpieProviderKey(apiKey: String, defaultModel: String) {\n"
                    "        val role = ModelRole.Main\n"
                    "    }\n"
                    f"    fun openWirelessAdbPairing(canUseMika: Boolean = true) =\n        {eb}\n"
                    "    fun unrelated() = app.openMikaStandaloneActivity(openPhoneSetup = false)\n"
                    "}\n",
                ),
                expect_pass=True,
            )

        # IT3-DEFECT-02: negative bypasses hidden behind trailing &&\n
        _mutate_and_assert(
            "STATIC-MIKA-BRIDGE-01",
            "hidden_openPhoneSetup_false_after_and_and",
            lambda r: _write_text(
                r / kt_mika,
                "package com.ombhrum.fabushi.mika\n"
                "class TelegramMikaChannelBridge {\n"
                "    fun syncMagpieProviderKey(apiKey: String, defaultModel: String) {\n"
                "        val role = ModelRole.Main\n"
                "    }\n"
                "    fun openWirelessAdbPairing() =\n"
                "        canRoutePhoneSetup() &&\n"
                "            app.openMikaStandaloneActivity(openPhoneSetup = false)\n"
                "}\n",
            ),
            expect_pass=False,
        )
        _mutate_and_assert(
            "STATIC-MIKA-BRIDGE-01",
            "hidden_bare_Role_Main_after_and_and",
            lambda r: _write_text(
                r / kt_mika,
                "package com.ombhrum.fabushi.mika\n"
                "class TelegramMikaChannelBridge {\n"
                "    fun syncMagpieProviderKey() =\n"
                "        applyMain(ModelRole.Main) &&\n"
                "            legacyFallback(Role.Main)\n"
                "    fun openWirelessAdbPairing() = app.openMikaStandaloneActivity(openPhoneSetup = true)\n"
                "}\n",
            ),
            expect_pass=False,
        )
        scanned_cont = _scan_kotlin_expr_body(
            "canUseMika &&\n    openMika()\nfun unrelated() = 99\n", 0
        )
        self.assertIn("openMika()", scanned_cont)
        self.assertNotIn("unrelated", scanned_cont)

        # IT3-DEFECT-03: stale v-prefixed / 2-part / underscore version literals in STATIC-PARITY-01
        for label, rt_expr in (
            ("v_prefixed_stale", 'if self.test_mode { "v2.5.0-test".to_string() } else { env!("CARGO_PKG_VERSION").to_string() }'),
            ("v_two_part_stale", 'if self.test_mode { "v2.5".to_string() } else { env!("CARGO_PKG_VERSION").to_string() }'),
            ("underscore_beta_stale", 'if self.test_mode { "2.5.0_beta".to_string() } else { env!("CARGO_PKG_VERSION").to_string() }'),
        ):
            _mutate_and_assert(
                "STATIC-PARITY-01",
                label,
                lambda r, expr=rt_expr: _write_text(
                    r / "mobile/android/rust/mahayana_android_host/src/lib.rs",
                    'pub fn dispatch(&self, method: &str) -> Value {\n'
                    '    match method {\n'
                    '        "feature.info" => Ok(json!({\n'
                    f'            "runtimeVersion": {expr},\n'
                    '            "desktopParityVersion": "2.7.1",\n'
                    '            "desktopParityCommit": "f4dbe5462d",\n'
                    '        })),\n'
                    '        _ => Ok(json!({})),\n'
                    '    }\n'
                    '}\n',
                ),
                expect_pass=False,
            )

        _mutate_and_assert(
            "STATIC-PARITY-01",
            "format_placeholder_with_cargo_pkg_version_pass",
            lambda r: _write_text(
                r / "mobile/android/rust/mahayana_android_host/src/lib.rs",
                'pub fn dispatch(&self, method: &str) -> Value {\n'
                '    match method {\n'
                '        "feature.info" => Ok(json!({\n'
                '            "runtimeVersion": if self.test_mode { format!("{}-test", env!("CARGO_PKG_VERSION")) } else { env!("CARGO_PKG_VERSION").to_string() },\n'
                '            "desktopParityVersion": "2.7.1",\n'
                '            "desktopParityCommit": "f4dbe5462d",\n'
                '        })),\n'
                '        _ => Ok(json!({})),\n'
                '    }\n'
                '}\n',
            ),
            expect_pass=True,
        )

    def test_it4_lzma_toml_cdh_extra_and_bigint_hardening(self) -> None:
        def _rewrap_bundle_hashes(bundle: Path) -> None:
            apks = sorted(p for p in bundle.glob("*.apk") if not p.is_symlink() and p.is_file())
            primary = next(p for p in apks if p.name.endswith("-githubRelease.apk"))
            manifest_path = bundle / "fabushi-android-update.json"
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            data["sha256"] = sha256_file(primary)
            data["size"] = primary.stat().st_size
            manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            sha_lines = [f"{sha256_file(p)}  {p.name}" for p in apks]
            sha_lines.append(f"{sha256_file(manifest_path)}  {manifest_path.name}")
            (bundle / "SHA256SUMS").write_bytes(("\n".join(sha_lines) + "\n").encode("utf-8"))

        def _run_cli_json(argv: list[str]) -> tuple[int, dict[str, Any], str]:
            out = io.StringIO()
            err = io.StringIO()
            rc = main(argv, stdout=out, stderr=err)
            self.assertEqual(err.getvalue(), "", f"Unexpected stderr for {argv}: {err.getvalue()!r}")
            payload = json.loads(out.getvalue())
            return rc, payload, out.getvalue()

        def _checks_map(payload: dict[str, Any]) -> dict[str, dict[str, Any]]:
            return {c["id"]: c for c in payload["checks"]}

        def _build_custom_apk_zip(
            primary: Path,
            *,
            rootfs_cdh_extra: bytes | None = None,
            rootfs_lfh_extra: bytes | None = None,
            rootfs_cdh_zip64: bool = False,
            rootfs_lfh_zip64: bool = False,
            zip64_eocd: bool = False,
            apk_sig_block: bool = False,
            eocd_comment: bytes = b"",
            prepend_bytes: bytes = b"",
        ) -> None:
            """Construct a custom PKWARE-compliant ZIP APK for CDH/EOCD/ZIP64 positive & negative tests."""
            with zipfile.ZipFile(primary, "r") as zf_in:
                orig_items = [(info, zf_in.read(info)) for info in zf_in.infolist()]

            buf = bytearray()
            cdh_records: list[bytes] = []
            for info, payload in orig_items:
                fname_b = info.filename.encode("utf-8")
                crc = zlib.crc32(payload) & 0xFFFFFFFF
                is_rf = info.filename == "assets/runtime/rootfs.tar.xz"
                if is_rf:
                    comp_data = payload
                    ctype = zipfile.ZIP_STORED
                else:
                    comp_data = zlib.compress(payload)[2:-4]
                    ctype = zipfile.ZIP_DEFLATED

                lh_off = len(buf)
                if is_rf and rootfs_lfh_zip64:
                    lfh_comp = 0xFFFFFFFF
                    lfh_uncomp = 0xFFFFFFFF
                    lfh_ex = (
                        rootfs_lfh_extra
                        if rootfs_lfh_extra is not None
                        else struct.pack("<HHQQ", 0x0001, 16, len(payload), len(comp_data))
                    )
                else:
                    lfh_comp = len(comp_data)
                    lfh_uncomp = len(payload)
                    lfh_ex = rootfs_lfh_extra if (is_rf and rootfs_lfh_extra is not None) else b""

                buf.extend(
                    struct.pack(
                        "<4sHHHHHIIIHH",
                        _ZIP_LFH_MAGIC,
                        45 if (is_rf and rootfs_lfh_zip64) else 20,
                        0,
                        ctype,
                        0,
                        0,
                        crc,
                        lfh_comp,
                        lfh_uncomp,
                        len(fname_b),
                        len(lfh_ex),
                    )
                )
                buf.extend(fname_b)
                buf.extend(lfh_ex)
                buf.extend(comp_data)

                if is_rf and rootfs_cdh_zip64:
                    cdh_comp = 0xFFFFFFFF
                    cdh_uncomp = 0xFFFFFFFF
                    cdh_ex = (
                        rootfs_cdh_extra
                        if rootfs_cdh_extra is not None
                        else struct.pack("<HHQQ", 0x0001, 16, len(payload), len(comp_data))
                    )
                else:
                    cdh_comp = len(comp_data)
                    cdh_uncomp = len(payload)
                    cdh_ex = rootfs_cdh_extra if (is_rf and rootfs_cdh_extra is not None) else b""

                cdh_records.append(
                    struct.pack(
                        "<4sHHHHHHIIIHHHHHII",
                        _ZIP_CDH_MAGIC,
                        45 if (is_rf and rootfs_cdh_zip64) else 20,
                        45 if (is_rf and rootfs_cdh_zip64) else 20,
                        0,
                        ctype,
                        0,
                        0,
                        crc,
                        cdh_comp,
                        cdh_uncomp,
                        len(fname_b),
                        len(cdh_ex),
                        0,
                        0,
                        0,
                        0,
                        lh_off,
                    )
                    + fname_b
                    + cdh_ex
                )

            if apk_sig_block:
                # Minimal APK Signing Block v2 structure between LFH entries and Central Directory
                pair_val = b"\x00" * 16
                pair = struct.pack("<QI", 4 + len(pair_val), 0x7109871A) + pair_val
                block_body_size = len(pair) + 8 + 16
                buf.extend(struct.pack("<Q", block_body_size))
                buf.extend(pair)
                buf.extend(struct.pack("<Q", block_body_size))
                buf.extend(b"APK Sig Block 42")

            cd_offset = len(buf)
            for rec in cdh_records:
                buf.extend(rec)
            cd_size = len(buf) - cd_offset

            if zip64_eocd:
                z64_eocd_off = len(buf)
                buf.extend(
                    struct.pack(
                        "<4sQHHIIQQQQ",
                        _ZIP_Z64_EOCD_MAGIC,
                        44,
                        45,
                        45,
                        0,
                        0,
                        len(cdh_records),
                        len(cdh_records),
                        cd_size,
                        cd_offset,
                    )
                )
                buf.extend(
                    struct.pack(
                        "<4sIQI",
                        _ZIP_Z64_LOCATOR_MAGIC,
                        0,
                        z64_eocd_off,
                        1,
                    )
                )

            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(cdh_records),
                    len(cdh_records),
                    cd_size,
                    cd_offset,
                    len(eocd_comment),
                )
            )
            buf.extend(eocd_comment)
            primary.write_bytes(prepend_bytes + bytes(buf))

        # ------------------------------------------------------------------
        # 1. DEFECT-IT4-01: Corrupt ZIP_LZMA entries fail closed with valid JSON
        # ------------------------------------------------------------------
        for label, target_entry, corrupt_mode in (
            ("ATK-CRASH-LZMA-PROPS", "classes.dex", "props"),
            ("ATK-CRASH-LZMA-BODY", "classes.dex", "body"),
            ("ATK-CRASH-LZMA-ROOTFS", "assets/runtime/rootfs.tar.xz", "props"),
        ):
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                with zipfile.ZipFile(primary, "r") as zf_in:
                    orig_items = [(i, zf_in.read(i)) for i in zf_in.infolist()]
                with zipfile.ZipFile(primary, "w") as zf_out:
                    for i, d in orig_items:
                        ct = zipfile.ZIP_LZMA if i.filename == target_entry else i.compress_type
                        zf_out.writestr(i.filename, d, compress_type=ct)
                with zipfile.ZipFile(primary, "r") as zf_in:
                    ci = zf_in.getinfo(target_entry)
                raw = bytearray(primary.read_bytes())
                fn_l, ex_l = struct.unpack_from("<HH", raw, ci.header_offset + 26)
                data_off = ci.header_offset + 30 + fn_l + ex_l
                if corrupt_mode == "props":
                    raw[data_off + 4] = 0xFF
                else:
                    for idx_b in range(data_off + 9, min(len(raw), data_off + ci.compress_size)):
                        raw[idx_b] ^= 0x55
                primary.write_bytes(bytes(raw))
                _rewrap_bundle_hashes(bundle)

                rc, payload, _ = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} expected rc=1")
                cmap = _checks_map(payload)
                self.assertEqual(
                    cmap[f"APK-ARCHIVE-{primary.name}"]["status"],
                    "FAIL",
                    f"{label} should fail APK-ARCHIVE",
                )
                if target_entry == "assets/runtime/rootfs.tar.xz":
                    self.assertEqual(
                        cmap[f"APK-ROOTFS-{primary.name}"]["status"],
                        "FAIL",
                        f"{label} should fail APK-ROOTFS",
                    )
                # Ensure remaining APKs were NOT skipped
                self.assertEqual(
                    cmap["APK-ARCHIVE-Fabushi-Telegram-Mika-v2.7.0-release.apk"]["status"],
                    "PASS",
                    f"{label} aborted remaining release APK checks",
                )
                self.assertEqual(
                    cmap["APK-ARCHIVE-Fabushi-Telegram-Mika-v2.7.0-debug.apk"]["status"],
                    "PASS",
                    f"{label} aborted remaining debug APK checks",
                )

        # ------------------------------------------------------------------
        # 2. DEFECT-IT4-02: Iterative TOML flattening & RecursionError guard
        # ------------------------------------------------------------------
        for label, rel_toml, payload_text, expected_fail_id in (
            (
                "ATK-CRASH-TOML-1000",
                "mobile/android/rust/Cargo.toml",
                "[" + ".".join(["a"] * 1000) + "]\nx = 1\n",
                "STATIC-CARGO-PROFILE-01",
            ),
            (
                "ATK-CRASH-TOML-600x600",
                "mobile/android/rust/Cargo.toml",
                "[" + ".".join(["a"] * 600) + "]\n" + ".".join(["b"] * 600) + " = 1\n",
                "STATIC-CARGO-PROFILE-01",
            ),
            (
                "ATK-CRASH-TOML-HOST",
                "mobile/android/rust/mahayana_android_host/Cargo.toml",
                "[" + ".".join(["a"] * 1000) + "]\nx = 1\n",
                "STATIC-VERSION-01",
            ),
            (
                "ATK-CRASH-TOML-INLINE-ARRAY",
                "mobile/android/rust/Cargo.toml",
                "arr = " + ("[" * 600) + "1" + ("]" * 600) + "\n",
                "STATIC-CARGO-PROFILE-01",
            ),
        ):
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                _write_text(root / rel_toml, payload_text)
                rc, payload, _ = _run_cli_json(
                    ["--mode=static", f"--repo-root={root}", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} expected rc=1")
                cmap = _checks_map(payload)
                self.assertEqual(
                    cmap[expected_fail_id]["status"],
                    "FAIL",
                    f"{label} expected {expected_fail_id}=FAIL: {cmap[expected_fail_id]}",
                )

        # Positive iterative TOML check: deep unrelated table alongside valid profiles does not crash
        deep_plus_valid = (
            "[profile.dev]\ndebug = 0\nstrip = \"debuginfo\"\nincremental = false\n"
            "[" + ".".join(["deep"] * 600) + "]\n" + ".".join(["sub"] * 600) + " = 42\n"
        )
        parsed_deep = parse_toml_sections(deep_plus_valid)
        self.assertEqual(parsed_deep.get("profile.dev", {}).get("debug"), "0")
        self.assertEqual(parsed_deep.get("profile.dev", {}).get("strip"), '"debuginfo"')

        # ------------------------------------------------------------------
        # 3. DEFECT-IT4-03: Raw CDH sentinel & CDH extra TLV/ZIP64 validation
        # ------------------------------------------------------------------
        # Negative CDH attacks (ALL must exit rc=1, stderr="", APK-ROOTFS-* = FAIL)
        cdh_attacks: list[tuple[str, dict[str, Any], str]] = [
            (
                "ATK-CDH-NONZ64-SPOOF-0001",
                {"rootfs_cdh_extra": struct.pack("<HHQQ", 0x0001, 16, 99999, 1)},
                "non-sentinel CDH",
            ),
            (
                "CDH-DUP-0001-NONZ64",
                {"rootfs_cdh_extra": struct.pack("<HHQQ", 0x0001, 16, 76, 76) * 2},
                "non-sentinel CDH",
            ),
            (
                "CDH-DUP-0001-Z64",
                {
                    "rootfs_cdh_zip64": True,
                    "rootfs_lfh_zip64": True,
                    "zip64_eocd": True,
                    "rootfs_cdh_extra": struct.pack("<HHQQ", 0x0001, 16, 76, 76) * 2,
                },
                "duplicate CDH ZIP64",
            ),
            (
                "CDH-ODD-0001-DS17-NONZ64",
                {"rootfs_cdh_extra": struct.pack("<HHQQB", 0x0001, 17, 76, 76, 0xAA)},
                "non-sentinel CDH",
            ),
            (
                "CDH-ODD-0001-DS17-Z64",
                {
                    "rootfs_cdh_zip64": True,
                    "rootfs_lfh_zip64": True,
                    "zip64_eocd": True,
                    "rootfs_cdh_extra": struct.pack("<HHQQB", 0x0001, 17, 76, 76, 0xAA),
                },
                "data_size=17",
            ),
            (
                "CDH-TRAIL-NZ-1B",
                {"rootfs_cdh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x01"},
                "malformed trailing CDH extra bytes",
            ),
            (
                "CDH-TRAIL-NZ-3B",
                {"rootfs_cdh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\xDE\xAD\xBE"},
                "malformed trailing CDH extra bytes",
            ),
        ]
        for label, kwargs, expected_substr in cdh_attacks:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                _build_custom_apk_zip(primary, **kwargs)
                _rewrap_bundle_hashes(bundle)
                rc, payload, _ = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} evaded CDH extra check (rc={rc})")
                rf_check = _checks_map(payload)[f"APK-ROOTFS-{primary.name}"]
                self.assertEqual(rf_check["status"], "FAIL", f"{label} should fail APK-ROOTFS")
                self.assertIn(expected_substr, rf_check["detail"], f"{label} detail: {rf_check['detail']}")

        # Direct unit checks on _validate_cdh_extra_field (TLV overflow, missing 0x0001, size/offset mismatches)
        zi_dummy = zipfile.ZipInfo("assets/runtime/rootfs.tar.xz")
        zi_dummy.file_size = 76
        zi_dummy.compress_size = 76
        zi_dummy.header_offset = 100
        zi_dummy.extra = struct.pack("<HHI", 0xD935, 0xFFFF, 0)
        err_cdh_ovf = _validate_cdh_extra_field(zi_dummy.extra, 76, 76, 100, 0, zi_dummy)
        self.assertIsNotNone(err_cdh_ovf)
        self.assertIn("overflows", err_cdh_ovf or "")

        zi_dummy.extra = b""
        err_missing_z64 = _validate_cdh_extra_field(b"", 0xFFFFFFFF, 0xFFFFFFFF, 100, 0, zi_dummy)
        self.assertIsNotNone(err_missing_z64)
        self.assertIn("without ZIP64", err_missing_z64 or "")

        zi_dummy.extra = struct.pack("<HHQQQ", 0x0001, 24, 76, 76, 999999)
        err_bad_rel = _validate_cdh_extra_field(zi_dummy.extra, 0xFFFFFFFF, 0xFFFFFFFF, 100, 0, zi_dummy)
        self.assertIsNotNone(err_bad_rel)
        self.assertIn("header_offset mismatch", err_bad_rel or "")

        zi_dummy.extra = struct.pack("<HHQQI", 0x0001, 20, 76, 76, 0)
        err_bad_ds20 = _validate_cdh_extra_field(zi_dummy.extra, 0xFFFFFFFF, 0xFFFFFFFF, 100, 0, zi_dummy)
        self.assertIsNotNone(err_bad_ds20)
        self.assertIn("data_size=20", err_bad_ds20 or "")

        zi_dummy.extra = struct.pack("<HHQQQ", 0x0001, 24, 76, 76, 100)
        self.assertIsNone(
            _validate_cdh_extra_field(zi_dummy.extra, 0xFFFFFFFF, 0xFFFFFFFF, 100, 0, zi_dummy)
        )

        # Positive CDH/ZIP64/EOCD/SigningBlock/concat variants (ALL must exit rc=0, 12/12 PASS)
        positive_variants: list[tuple[str, dict[str, Any]]] = [
            (
                "POS-Z64-CDH-SMALL-ROOTFS",
                {"rootfs_cdh_zip64": True, "rootfs_lfh_zip64": True, "zip64_eocd": True},
            ),
            (
                "POS-APK-SIG-BLOCK-V2-STD",
                {"apk_sig_block": True},
            ),
            (
                "POS-APK-SIG-BLOCK-V2-Z64",
                {
                    "rootfs_cdh_zip64": True,
                    "rootfs_lfh_zip64": True,
                    "zip64_eocd": True,
                    "apk_sig_block": True,
                },
            ),
            (
                "POS-EOCD-COMMENT",
                {"eocd_comment": b"Fabushi Android v2.7.0 signed release archive"},
            ),
            (
                "POS-CDH-ZIPALIGN-ZERO-PAD-1B",
                {
                    "rootfs_cdh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x00",
                    "rootfs_lfh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x00",
                },
            ),
            (
                "POS-CDH-ZIPALIGN-ZERO-PAD-2B",
                {
                    "rootfs_cdh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x00\x00",
                    "rootfs_lfh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x00\x00",
                },
            ),
            (
                "POS-CDH-ZIPALIGN-ZERO-PAD-3B",
                {
                    "rootfs_cdh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x00\x00\x00",
                    "rootfs_lfh_extra": struct.pack("<HH4s", 0xD935, 4, b"\x00" * 4) + b"\x00\x00\x00",
                },
            ),
        ]
        for label, kwargs in positive_variants:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                _build_custom_apk_zip(primary, **kwargs)
                _rewrap_bundle_hashes(bundle)
                rc, payload, _ = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 0, f"{label} regressed (rc={rc}): {payload}")
                self.assertTrue(payload["passed"], f"{label} expected passed=True")

        # Negative (IT6-FIX-01): Prepended concat=16 ZIP64 APK MUST fail closed on all 3 checks
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "NEG-PREPENDED-CONCAT16-Z64")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            _build_custom_apk_zip(
                primary,
                rootfs_cdh_zip64=True,
                rootfs_lfh_zip64=True,
                zip64_eocd=True,
                prepend_bytes=b"\x00" * 16,
            )
            _rewrap_bundle_hashes(bundle)
            rc, payload, _ = _run_cli_json(
                ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
            )
            self.assertEqual(rc, 1, f"NEG-PREPENDED-CONCAT16-Z64 evaded check: {payload}")
            cmap = _checks_map(payload)
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                self.assertEqual(cmap[f"{pref}-{primary.name}"]["status"], "FAIL")

        # Direct + CLI negative check (IT6-FIX-01): EOCD comment containing PK\x05\x06 MUST fail closed
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "direct_eocd_magic_comment")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf_in:
                rf_ref = zf_in.getinfo("assets/runtime/rootfs.tar.xz")
            _build_custom_apk_zip(
                primary,
                eocd_comment=b"comment-with-fake-" + _ZIP_EOCD_MAGIC + b"-tail",
            )
            raw_bytes = primary.read_bytes()
            rec, rec_err = _read_raw_cdh_for_entry(
                io.BytesIO(raw_bytes), len(raw_bytes), rf_ref
            )
            self.assertIsNone(rec)
            self.assertIsNotNone(rec_err)
            self.assertIn("PK\\x05\\x06", rec_err or "")
            _rewrap_bundle_hashes(bundle)
            rc, payload, _ = _run_cli_json(
                ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
            )
            self.assertEqual(rc, 1)
            cmap = _checks_map(payload)
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                self.assertEqual(cmap[f"{pref}-{primary.name}"]["status"], "FAIL")

        # Positive CLI checks: N-ZIP-02 (force_zip64=True) & W3-02d-z64 (streaming ZIP64)
        class _It4NonSeekableSink(io.RawIOBase):
            def __init__(self) -> None:
                self._buf = bytearray()

            def writable(self) -> bool:
                return True

            def seekable(self) -> bool:
                return False

            def write(self, b: Any) -> int:
                view = memoryview(b)
                self._buf.extend(view)
                return len(view)

            def getvalue(self) -> bytes:
                return bytes(self._buf)

        for label, streaming_z64 in (("N-ZIP-02-CLI", False), ("W3-02d-z64-CLI", True)):
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                with zipfile.ZipFile(primary, "r") as zf_in:
                    orig_items = [(i, zf_in.read(i)) for i in zf_in.infolist()]
                if streaming_z64:
                    sink = _It4NonSeekableSink()
                    with zipfile.ZipFile(sink, "w") as zf_out:
                        for i, d in orig_items:
                            zi = zipfile.ZipInfo(i.filename)
                            zi.compress_type = i.compress_type
                            with zf_out.open(
                                zi, "w", force_zip64=(i.filename == "assets/runtime/rootfs.tar.xz")
                            ) as wfh:
                                wfh.write(d)
                    primary.write_bytes(sink.getvalue())
                else:
                    with zipfile.ZipFile(primary, "w") as zf_out:
                        for i, d in orig_items:
                            if i.filename == "assets/runtime/rootfs.tar.xz":
                                with zf_out.open(i.filename, "w", force_zip64=True) as wfh:
                                    wfh.write(d)
                            else:
                                zf_out.writestr(i.filename, d, compress_type=i.compress_type)
                _rewrap_bundle_hashes(bundle)
                rc, payload, _ = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 0, f"{label} regressed (rc={rc}): {payload}")
                self.assertTrue(payload["passed"], f"{label} expected passed=True")

        # ------------------------------------------------------------------
        # 4. DEFECT-IT4-04: Oversized >4300-digit versionCode fails cleanly
        # ------------------------------------------------------------------
        bigint_str = "9" * 5000
        for label, rel_gradle in (
            ("GRADLE-BIGINT-APP", "mobile/android/app/build.gradle"),
            ("GRADLE-BIGINT-MIKA", "mobile/android/mika-agent/build.gradle.kts"),
        ):
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                target_file = root / rel_gradle
                target_file.write_text(
                    target_file.read_text(encoding="utf-8").replace("20700", bigint_str),
                    encoding="utf-8",
                )
                rc, payload, _ = _run_cli_json(
                    ["--mode=static", f"--repo-root={root}", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} expected rc=1")
                v_check = _checks_map(payload)["STATIC-VERSION-01"]
                self.assertEqual(v_check["status"], "FAIL", f"{label} should fail STATIC-VERSION-01")
                self.assertIn("oversized integer literal", v_check["detail"])

        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "cli_bigint_vc")
            out = io.StringIO()
            err = io.StringIO()
            rc_cli = main(
                ["--mode=apk", f"--apk-dir={bundle}", f"--version-code={bigint_str}"],
                stdout=out,
                stderr=err,
            )
            self.assertEqual(rc_cli, 2)
            self.assertIn("exceeds Android 32-bit signed max", err.getvalue())
            self.assertNotIn("Traceback", err.getvalue())

    def test_it5_zip_7075_nul_toml_collision_xml_enc_and_gradle_hardening(self) -> None:
        def _rewrap_bundle_hashes(bundle: Path) -> None:
            apks = sorted(p for p in bundle.glob("*.apk") if not p.is_symlink() and p.is_file())
            primary = next(p for p in apks if p.name.endswith("-githubRelease.apk"))
            manifest_path = bundle / "fabushi-android-update.json"
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            data["sha256"] = sha256_file(primary)
            data["size"] = primary.stat().st_size
            manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            sha_lines = [f"{sha256_file(p)}  {p.name}" for p in apks]
            sha_lines.append(f"{sha256_file(manifest_path)}  {manifest_path.name}")
            (bundle / "SHA256SUMS").write_bytes(("\n".join(sha_lines) + "\n").encode("utf-8"))

        def _run_cli_json(argv: list[str]) -> tuple[int, dict[str, Any]]:
            out = io.StringIO()
            err = io.StringIO()
            rc = main(argv, stdout=out, stderr=err)
            self.assertEqual(err.getvalue(), "", f"Unexpected stderr for {argv}: {err.getvalue()!r}")
            payload = json.loads(out.getvalue())
            return rc, payload

        def _checks_map(payload: dict[str, Any]) -> dict[str, dict[str, Any]]:
            return {c["id"]: c for c in payload["checks"]}

        def _make_7075_extra(raw_fname: bytes, unicode_name: str) -> bytes:
            up_bytes = unicode_name.encode("utf-8")
            crc = zlib.crc32(raw_fname) & 0xFFFFFFFF
            return struct.pack("<HHBI", 0x7075, 5 + len(up_bytes), 1, crc) + up_bytes

        def _write_raw_apk_zip(
            apk_path: Path,
            entries: list[tuple[bytes, bytes, int, bytes, int]],
        ) -> None:
            """Write raw PKWARE ZIP from list of (raw_fname, payload, compress_type, cdh_extra, disk_start)."""
            buf = bytearray()
            cdh_records: list[bytes] = []
            for raw_fname, payload, ctype, cdh_extra, disk_start in entries:
                crc = zlib.crc32(payload) & 0xFFFFFFFF
                if ctype == zipfile.ZIP_STORED:
                    comp_data = payload
                else:
                    comp_data = zlib.compress(payload)[2:-4]
                lh_off = len(buf)
                buf.extend(
                    struct.pack(
                        "<4sHHHHHIIIHH",
                        _ZIP_LFH_MAGIC,
                        20,
                        0,
                        ctype,
                        0,
                        0,
                        crc,
                        len(comp_data),
                        len(payload),
                        len(raw_fname),
                        0,
                    )
                )
                buf.extend(raw_fname)
                buf.extend(comp_data)
                cdh_records.append(
                    struct.pack(
                        "<4sHHHHHHIIIHHHHHII",
                        _ZIP_CDH_MAGIC,
                        20,
                        20,
                        0,
                        ctype,
                        0,
                        0,
                        crc,
                        len(comp_data),
                        len(payload),
                        len(raw_fname),
                        len(cdh_extra),
                        0,
                        disk_start,
                        0,
                        0,
                        lh_off,
                    )
                    + raw_fname
                    + cdh_extra
                )
            cd_offset = len(buf)
            for rec in cdh_records:
                buf.extend(rec)
            cd_size = len(buf) - cd_offset
            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(cdh_records),
                    len(cdh_records),
                    cd_size,
                    cd_offset,
                    0,
                )
            )
            apk_path.write_bytes(bytes(buf))

        def _base_entries(primary: Path) -> list[tuple[bytes, bytes, int, bytes, int]]:
            with zipfile.ZipFile(primary, "r") as zf_in:
                return [
                    (i.filename.encode("utf-8"), zf_in.read(i), i.compress_type, b"", 0)
                    for i in zf_in.infolist()
                ]

        bad_elf_4kb = _build_synthetic_elf64(
            e_type=_ELF_ET_DYN,
            e_machine=_ELF_EM_AARCH64,
            pt_loads=(0x1000,),
        )

        # ------------------------------------------------------------------
        # 1. IT5-FIX-01: ZIP 0x7075, NUL-byte shadowing & CHK-CDH-NONZ64-DISK1
        # ------------------------------------------------------------------
        zip_attacks: list[tuple[str, Any, tuple[str, ...]]] = [
            (
                "ATK-7075-ROOTFS-DEFLATED-SWAP",
                lambda base: [
                    (
                        b"assets/runtime/rootfs.tar.xz",
                        b"COMPRESSED_NOT_XZ" * 10,
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(b"assets/runtime/rootfs.tar.xz", "decoy_hidden.bin"),
                        0,
                    )
                    if fn == b"assets/runtime/rootfs.tar.xz"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ]
                + [
                    (
                        b"decoy_carrier.bin",
                        next(d for fn, d, _, _, _ in base if fn == b"assets/runtime/rootfs.tar.xz"),
                        zipfile.ZIP_STORED,
                        _make_7075_extra(b"decoy_carrier.bin", "assets/runtime/rootfs.tar.xz"),
                        0,
                    )
                ],
                ("APK-ARCHIVE", "APK-ROOTFS"),
            ),
            (
                "ATK-7075-DUP-RAW-SHADOW-ROOTFS",
                lambda base: [
                    (
                        b"assets/runtime/rootfs.tar.xz",
                        b"COMPRESSED_SHADOW_GARBAGE" * 8,
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(
                            b"assets/runtime/rootfs.tar.xz", "harmless_shadow_alias.txt"
                        ),
                        0,
                    )
                ]
                + list(base),
                ("APK-ARCHIVE", "APK-ROOTFS"),
            ),
            (
                "ATK-7075-ROOTFS-MISSING-ANDROID",
                lambda base: [
                    (
                        b"totally_wrong_android_path.bin",
                        d,
                        zipfile.ZIP_STORED,
                        _make_7075_extra(
                            b"totally_wrong_android_path.bin", "assets/runtime/rootfs.tar.xz"
                        ),
                        0,
                    )
                    if fn == b"assets/runtime/rootfs.tar.xz"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ],
                ("APK-ARCHIVE", "APK-ROOTFS"),
            ),
            (
                "ATK-7075-ELF-4KB-SWAP",
                lambda base: [
                    (
                        b"lib/arm64-v8a/libmahayana_app_host.so",
                        bad_elf_4kb,
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(
                            b"lib/arm64-v8a/libmahayana_app_host.so", "decoy_bad_elf.bin"
                        ),
                        0,
                    )
                    if fn == b"lib/arm64-v8a/libmahayana_app_host.so"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ]
                + [
                    (
                        b"decoy_good_elf.bin",
                        next(
                            d
                            for fn, d, _, _, _ in base
                            if fn == b"lib/arm64-v8a/libmahayana_app_host.so"
                        ),
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(
                            b"decoy_good_elf.bin", "lib/arm64-v8a/libmahayana_app_host.so"
                        ),
                        0,
                    )
                ],
                ("APK-ARCHIVE", "APK-ELF16K"),
            ),
            (
                "ATK-7075-AXML-AND-DEX-SWAP",
                lambda base: [
                    (
                        b"AndroidManifest.xml",
                        b"NOT_AXML_GARBAGE",
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(b"AndroidManifest.xml", "decoy_bad_m.bin"),
                        0,
                    )
                    if fn == b"AndroidManifest.xml"
                    else (
                        b"classes.dex",
                        b"NOT_DEX_GARBAGE",
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(b"classes.dex", "decoy_bad_d.bin"),
                        0,
                    )
                    if fn == b"classes.dex"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ]
                + [
                    (
                        b"decoy_good_m.bin",
                        next(d for fn, d, _, _, _ in base if fn == b"AndroidManifest.xml"),
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(b"decoy_good_m.bin", "AndroidManifest.xml"),
                        0,
                    ),
                    (
                        b"decoy_good_d.bin",
                        next(d for fn, d, _, _, _ in base if fn == b"classes.dex"),
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(b"decoy_good_d.bin", "classes.dex"),
                        0,
                    ),
                ],
                ("APK-ARCHIVE",),
            ),
            (
                "ATK-NULBYTE-ELF-4KB-SWAP",
                lambda base: [
                    (
                        b"lib/arm64-v8a/libmahayana_app_host.so",
                        bad_elf_4kb,
                        zipfile.ZIP_DEFLATED,
                        _make_7075_extra(
                            b"lib/arm64-v8a/libmahayana_app_host.so", "decoy_nul_elf.bin"
                        ),
                        0,
                    )
                    if fn == b"lib/arm64-v8a/libmahayana_app_host.so"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ]
                + [
                    (
                        b"lib/arm64-v8a/libmahayana_app_host.so\x00spoof",
                        next(
                            d
                            for fn, d, _, _, _ in base
                            if fn == b"lib/arm64-v8a/libmahayana_app_host.so"
                        ),
                        zipfile.ZIP_DEFLATED,
                        b"",
                        0,
                    )
                ],
                ("APK-ARCHIVE", "APK-ELF16K"),
            ),
            (
                "ATK-NULBYTE-ELF-MISSING-ANDROID",
                lambda base: [
                    (b"lib/arm64-v8a/libmahayana_app_host.so\x00hidden", d, ct, b"", 0)
                    if fn == b"lib/arm64-v8a/libmahayana_app_host.so"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ],
                ("APK-ARCHIVE", "APK-ELF16K"),
            ),
            (
                "ATK-NULBYTE-AXML-DEX-MISSING-ANDROID",
                lambda base: [
                    (b"AndroidManifest.xml\x00hidden", d, ct, b"", 0)
                    if fn == b"AndroidManifest.xml"
                    else (b"classes.dex\x00hidden", d, ct, b"", 0)
                    if fn == b"classes.dex"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ],
                ("APK-ARCHIVE",),
            ),
            (
                "ATK-7075-NUL-IN-UNICODE-PATH",
                lambda base: [
                    (
                        fn,
                        d,
                        ct,
                        _make_7075_extra(fn, "assets/runtime/rootfs.tar.xz\x00evil"),
                        0,
                    )
                    if fn == b"assets/runtime/rootfs.tar.xz"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ],
                ("APK-ARCHIVE", "APK-ROOTFS"),
            ),
            (
                "CHK-CDH-NONZ64-DISK1",
                lambda base: [
                    (fn, d, ct, ex, 1)
                    if fn == b"assets/runtime/rootfs.tar.xz"
                    else (fn, d, ct, ex, dk)
                    for fn, d, ct, ex, dk in base
                ],
                ("APK-ROOTFS",),
            ),
        ]

        for label, mutate_fn, expected_fail_prefixes in zip_attacks:
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                mutated = mutate_fn(_base_entries(primary))
                _write_raw_apk_zip(primary, mutated)
                _rewrap_bundle_hashes(bundle)
                rc, payload = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} evaded check (rc={rc}): {payload}")
                cmap = _checks_map(payload)
                for pref in expected_fail_prefixes:
                    cid = f"{pref}-{primary.name}"
                    self.assertEqual(
                        cmap[cid]["status"],
                        "FAIL",
                        f"{label} expected {cid}=FAIL, got: {cmap[cid]}",
                    )
                if label == "CHK-CDH-NONZ64-DISK1":
                    self.assertIn("disk_start=1", cmap[f"APK-ROOTFS-{primary.name}"]["detail"])

        # Positive IT5-FIX-01: harmless redundant 0x7075 (up_name == orig_filename) MUST PASS
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "POS-7075-REDUNDANT")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            base = _base_entries(primary)
            redundant = [
                (fn, d, ct, _make_7075_extra(fn, fn.decode("utf-8")), 0)
                if fn
                in {
                    b"AndroidManifest.xml",
                    b"lib/arm64-v8a/libmahayana_app_host.so",
                    b"assets/runtime/rootfs.tar.xz",
                }
                else (fn, d, ct, ex, dk)
                for fn, d, ct, ex, dk in base
            ]
            _write_raw_apk_zip(primary, redundant)
            _rewrap_bundle_hashes(bundle)
            rc, payload = _run_cli_json(
                ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
            )
            self.assertEqual(rc, 0, f"POS-7075-REDUNDANT regressed: {payload}")
            self.assertTrue(payload["passed"])

        # ------------------------------------------------------------------
        # 2. IT5-FIX-02: Strictly injective TOML table-path flattening
        # ------------------------------------------------------------------
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            ws_cargo = root / "mobile/android/rust/Cargo.toml"
            host_cargo = root / "mobile/android/rust/mahayana_android_host/Cargo.toml"
            lib_rs = root / "mobile/android/rust/mahayana_android_host/src/lib.rs"
            orig_ws = ws_cargo.read_text(encoding="utf-8")
            orig_host = host_cargo.read_text(encoding="utf-8")
            orig_lib = lib_rs.read_text(encoding="utf-8")

            toml_attacks: list[tuple[str, dict[Path, str], tuple[str, ...]]] = [
                (
                    "ATK-TOML-QUOTED-DOT-ONLY",
                    {
                        ws_cargo: (
                            '[workspace]\nmembers = ["mahayana_android_host"]\n'
                            '["profile.dev"]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                            '["profile.test"]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                            '["profile.release"]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                        )
                    },
                    ("STATIC-CARGO-PROFILE-01",),
                ),
                (
                    "ATK-TOML-QUOTED-DOT-OVERRIDE-BAD",
                    {
                        ws_cargo: (
                            '[workspace]\nmembers = ["mahayana_android_host"]\n'
                            '[profile.dev]\ndebug = 2\nstrip = "none"\nincremental = true\n'
                            '[profile.test]\ndebug = 2\nstrip = "none"\nincremental = true\n'
                            '[profile.release]\ndebug = 2\nstrip = "none"\nincremental = true\n'
                            '["profile.dev"]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                            '["profile.test"]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                            '["profile.release"]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                        )
                    },
                    ("STATIC-CARGO-PROFILE-01",),
                ),
                (
                    "ATK-TOML-EMPTY-KEY-PACKAGE-OVERRIDE",
                    {
                        host_cargo: (
                            '[package]\nname = "mahayana_android_host"\nversion = "1.0.0"\n'
                            'edition = "2021"\nlicense = "MIT"\n'
                            '["".package]\nversion = "2.7.0"\nlicense = "Apache-2.0"\n'
                        )
                    },
                    ("STATIC-VERSION-01",),
                ),
                (
                    "ATK-TOML-EMPTY-KEY-PROFILE-OVERRIDE",
                    {
                        ws_cargo: (
                            '[workspace]\nmembers = ["mahayana_android_host"]\n'
                            '[profile.dev]\ndebug = 2\nstrip = "none"\nincremental = true\n'
                            '[profile.test]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                            '[profile.release]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                            '["".profile.dev]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                        )
                    },
                    ("STATIC-CARGO-PROFILE-01",),
                ),
                (
                    "ATK-TOML-MULTI-EMPTY-KEY-PACKAGE",
                    {
                        host_cargo: (
                            '[package]\nname = "mahayana_android_host"\nversion = "0.1.0"\n'
                            'edition = "2021"\nlicense = "GPL-3.0"\n'
                            '[""."".package]\nversion = "2.7.0"\nlicense = "Apache-2.0"\n'
                        )
                    },
                    ("STATIC-VERSION-01",),
                ),
                (
                    "ATK-TOML-EMPTY-KEY-PARITY-AND-VERSION",
                    {
                        host_cargo: (
                            '[package]\nname = "mahayana_android_host"\nversion = "1.0.0"\n'
                            'edition = "2021"\nlicense = "MIT"\n'
                            '["".package]\nversion = "2.7.0"\nlicense = "Apache-2.0"\n'
                        ),
                        lib_rs: (
                            'pub fn dispatch(&self, method: &str) -> Value {\n'
                            '    match method {\n'
                            '        "feature.info" => {\n'
                            '            return Ok(json!({\n'
                            '                "platform": "android",\n'
                            '                "runtimeVersion": if self.test_mode { format!("{}-test", env!("CARGO_PKG_VERSION")) } else { env!("CARGO_PKG_VERSION").to_string() },\n'
                            '                "desktopParityVersion": "2.7.1",\n'
                            '                "desktopParityCommit": "f4dbe5462d",\n'
                            '            }));\n'
                            '        }\n'
                            '        _ => Ok(json!({})),\n'
                            '    }\n'
                            '}\n'
                        ),
                    },
                    ("STATIC-VERSION-01", "STATIC-PARITY-01"),
                ),
            ]

            for label, edits, expected_fails in toml_attacks:
                try:
                    for path_obj, content in edits.items():
                        path_obj.write_text(content, encoding="utf-8")
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 1, f"{label} bypassed check (rc={rc}): {payload}")
                    cmap = _checks_map(payload)
                    for cid in expected_fails:
                        self.assertEqual(
                            cmap[cid]["status"],
                            "FAIL",
                            f"{label} expected {cid}=FAIL: {cmap[cid]}",
                        )
                finally:
                    ws_cargo.write_text(orig_ws, encoding="utf-8")
                    host_cargo.write_text(orig_host, encoding="utf-8")
                    lib_rs.write_text(orig_lib, encoding="utf-8")

            # Positive IT5-FIX-02: valid [profile."dev"], inline table [profile] dev = {...}, and [profile.dev.package."*"]
            ws_cargo.write_text(
                '[workspace]\nmembers = ["mahayana_android_host"]\n'
                '[profile."dev"]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n'
                '[profile.dev.package."*"]\nopt-level = 2\n'
                '[profile]\ntest = { debug = 0, strip = "debuginfo", incremental = false }\n'
                '[profile.release]\ndebug = 0\nstrip = "debuginfo"\nincremental = false\n',
                encoding="utf-8",
            )
            rc, payload = _run_cli_json(["--mode=static", f"--repo-root={root}", "--json"])
            self.assertEqual(rc, 0, f"Positive TOML forms regressed: {payload}")
            self.assertEqual(_checks_map(payload)["STATIC-CARGO-PROFILE-01"]["status"], "PASS")
            ws_cargo.write_text(orig_ws, encoding="utf-8")

            # ------------------------------------------------------------------
            # 3. IT5-FIX-03: XML encoding LookupError / ValueError / UnicodeError
            # ------------------------------------------------------------------
            main_manifest = root / "mobile/android/app/src/main/AndroidManifest.xml"
            orig_manifest = main_manifest.read_bytes()
            for enc_name in (
                "nonexistent-encoding-xyz",
                "rot-13",
                "base64",
                "hex",
                "bz2",
                "zlib",
                "gbk",
                "shift_jis",
                "utf-16-le",
                "utf-16-be",
                "utf-32",
                "utf-7",
                "idna",
                "punycode",
            ):
                try:
                    main_manifest.write_bytes(
                        f'<?xml version="1.0" encoding="{enc_name}"?><manifest/>'.encode("ascii")
                    )
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 1, f"XML encoding {enc_name} expected rc=1")
                    cmap = _checks_map(payload)
                    self.assertEqual(len(cmap), 23, f"XML encoding {enc_name} aborted remaining checks")
                    self.assertEqual(
                        cmap["STATIC-MANIFEST-01"]["status"],
                        "FAIL",
                        f"XML encoding {enc_name} should fail STATIC-MANIFEST-01",
                    )
                    self.assertIn("Malformed or unreadable XML", cmap["STATIC-MANIFEST-01"]["detail"])
                finally:
                    main_manifest.write_bytes(orig_manifest)

            # ------------------------------------------------------------------
            # 4. IT5-FIX-04: Gradle Groovy octal, negative, fallthrough & arith
            # ------------------------------------------------------------------
            app_gradle = root / "mobile/android/app/build.gradle"
            mika_gradle = root / "mobile/android/mika-agent/build.gradle.kts"
            orig_app_gradle = app_gradle.read_text(encoding="utf-8")
            orig_mika_gradle = mika_gradle.read_text(encoding="utf-8")

            def _replace_once(src: str, old: str, new: str) -> str:
                self.assertIn(old, src, f"Template missing {old!r}")
                return src.replace(old, new, 1)

            default_vc_line = (
                "versionCode = (project.findProperty('versionCode') ?: '20700').toString().toInteger()"
            )
            default_vn_line = (
                "versionName = (project.findProperty('versionName') ?: '2.7.0').toString()"
            )

            gradle_attacks: list[tuple[str, Path, str]] = [
                (
                    "GRADLE-OCTAL-DIRECT-APP",
                    app_gradle,
                    _replace_once(orig_app_gradle, default_vc_line, "versionCode = 020700"),
                ),
                (
                    "GRADLE-LEADZERO-UNQUOTED-APP",
                    app_gradle,
                    _replace_once(
                        orig_app_gradle,
                        default_vc_line,
                        "versionCode = (project.findProperty('versionCode') ?: 0000020700).toString().toInteger()",
                    ),
                ),
                (
                    "GRADLE-LEADZERO-MIKA",
                    mika_gradle,
                    _replace_once(orig_mika_gradle, "?: 20700", "?: 0000020700"),
                ),
                (
                    "GRADLE-NEG-QUOTED-APP",
                    app_gradle,
                    _replace_once(
                        orig_app_gradle,
                        default_vc_line,
                        "versionCode = (project.findProperty('versionCode') ?: '-20700').toString().toInteger()",
                    ),
                ),
                (
                    "GRADLE-NEG-DIRECT-APP",
                    app_gradle,
                    _replace_once(orig_app_gradle, default_vc_line, "versionCode = -20700"),
                ),
                (
                    "GRADLE-ELVIS-FALLTHROUGH-APP",
                    app_gradle,
                    _replace_once(
                        orig_app_gradle,
                        default_vc_line,
                        "versionCode = (project.findProperty('v20700') ?: defaultVc)",
                    ),
                ),
                (
                    "GRADLE-ARITH-DIRECT-APP",
                    app_gradle,
                    _replace_once(orig_app_gradle, default_vc_line, "versionCode = 20700 - 100"),
                ),
                (
                    "GRADLE-ARITH-ELVIS-APP",
                    app_gradle,
                    _replace_once(
                        orig_app_gradle,
                        default_vc_line,
                        "versionCode = (project.findProperty('versionCode') ?: '20700').toString().toInteger() - 100",
                    ),
                ),
                (
                    "GRADLE-MIKA-ARITH",
                    mika_gradle,
                    _replace_once(orig_mika_gradle, "?: 20700", "?: 20700 - 100"),
                ),
                (
                    "GRADLE-VN-CONCAT-APP",
                    app_gradle,
                    _replace_once(
                        orig_app_gradle, default_vn_line, "versionName = '2.7.0' + '-dirty'"
                    ),
                ),
                (
                    "GRADLE-VN-ELVIS-FALLTHROUGH-APP",
                    app_gradle,
                    _replace_once(
                        orig_app_gradle,
                        default_vn_line,
                        "versionName = (project.findProperty('2.7.0') ?: staleVer)",
                    ),
                ),
                (
                    "GRADLE-VN-ELVIS-SUFFIX-APP",
                    app_gradle,
                    _replace_once(
                        orig_app_gradle,
                        default_vn_line,
                        "versionName = (project.findProperty('versionName') ?: '2.7.0').toString() + '-dirty'",
                    ),
                ),
                (
                    "GRADLE-MIKA-NEG",
                    mika_gradle,
                    _replace_once(orig_mika_gradle, "?: 20700", "?: -20700"),
                ),
                (
                    "GRADLE-MIKA-VN-CONCAT",
                    mika_gradle,
                    _replace_once(orig_mika_gradle, '?: "2.7.0"', '?: "2.7.0" + "-dirty"'),
                ),
            ]

            for label, target_file, mutated_text in gradle_attacks:
                try:
                    target_file.write_text(mutated_text, encoding="utf-8")
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 1, f"{label} bypassed STATIC-VERSION-01 (rc={rc}): {payload}")
                    v_check = _checks_map(payload)["STATIC-VERSION-01"]
                    self.assertEqual(
                        v_check["status"],
                        "FAIL",
                        f"{label} expected STATIC-VERSION-01=FAIL: {v_check}",
                    )
                finally:
                    app_gradle.write_text(orig_app_gradle, encoding="utf-8")
                    mika_gradle.write_text(orig_mika_gradle, encoding="utf-8")

            # Positive IT5-FIX-04: valid direct, unquoted Elvis, multiline Elvis, live Mika, and trailing comments
            positive_gradle_forms: list[tuple[str, str, str]] = [
                (
                    "POS-GRADLE-DIRECT-WITH-COMMENT",
                    _replace_once(
                        _replace_once(
                            orig_app_gradle,
                            default_vc_line,
                            "versionCode = 20700 // release bump",
                        ),
                        default_vn_line,
                        "versionName = '2.7.0' // release bump",
                    ),
                    """val resolvedVersionName: String =
    (project.findProperty("versionName")?.toString()?.trim()?.takeIf { it.isNotEmpty() }) ?: "2.7.0" // v2.7.0
val resolvedVersionCode: Int =
    (project.findProperty("versionCode")?.toString()?.trim()?.takeIf { it.isNotEmpty() })
        ?.let { raw ->
            raw.toIntOrNull()?.takeIf { it > 0 }
                ?: throw GradleException("Invalid -PversionCode='$raw'")
        } ?: 20700 // v2.7.0

android {
    packaging { jniLibs { useLegacyPackaging = true } }
    androidResources { noCompress += "xz" }
}
""",
                ),
                (
                    "POS-GRADLE-SPACE-DIRECT",
                    _replace_once(
                        _replace_once(orig_app_gradle, default_vc_line, "versionCode 20700"),
                        default_vn_line,
                        'versionName "2.7.0"',
                    ),
                    orig_mika_gradle,
                ),
                (
                    "POS-GRADLE-UNQUOTED-DOUBLEQUOTED-ELVIS",
                    _replace_once(
                        _replace_once(
                            orig_app_gradle,
                            default_vc_line,
                            "versionCode = (project.findProperty('versionCode') ?: 20700).toString().toInteger()",
                        ),
                        default_vn_line,
                        'versionName = (project.findProperty("versionName") ?: "2.7.0").toString()',
                    ),
                    orig_mika_gradle,
                ),
                (
                    "POS-GRADLE-MULTILINE-PAREN-ELVIS",
                    _replace_once(
                        _replace_once(
                            orig_app_gradle,
                            default_vc_line,
                            "versionCode = (\n            project.findProperty('versionCode') ?: \"20700\"\n        ).toString().toInteger()",
                        ),
                        default_vn_line,
                        "versionName = (\n            project.findProperty('versionName') ?: \"2.7.0\"\n        ).toString()",
                    ),
                    orig_mika_gradle,
                ),
            ]
            for label, app_text_v, mika_text_v in positive_gradle_forms:
                try:
                    app_gradle.write_text(app_text_v, encoding="utf-8")
                    mika_gradle.write_text(mika_text_v, encoding="utf-8")
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 0, f"{label} regressed (rc={rc}): {payload}")
                    self.assertEqual(_checks_map(payload)["STATIC-VERSION-01"]["status"], "PASS")
                finally:
                    app_gradle.write_text(orig_app_gradle, encoding="utf-8")
                    mika_gradle.write_text(orig_mika_gradle, encoding="utf-8")

    def test_it6_canonical_eocd_manifest_symlinks_elvis_and_multiline_hardening(self) -> None:
        def _rewrap_bundle_hashes(bundle: Path) -> None:
            apks = sorted(p for p in bundle.glob("*.apk") if not p.is_symlink() and p.is_file())
            primary = next(p for p in apks if p.name.endswith("-githubRelease.apk"))
            manifest_path = bundle / "fabushi-android-update.json"
            data = json.loads(manifest_path.read_text(encoding="utf-8"))
            data["sha256"] = sha256_file(primary)
            data["size"] = primary.stat().st_size
            manifest_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            sha_lines = [f"{sha256_file(p)}  {p.name}" for p in apks]
            sha_lines.append(f"{sha256_file(manifest_path)}  {manifest_path.name}")
            (bundle / "SHA256SUMS").write_bytes(("\n".join(sha_lines) + "\n").encode("utf-8"))

        def _run_cli_json(argv: list[str]) -> tuple[int, dict[str, Any]]:
            out = io.StringIO()
            err = io.StringIO()
            rc = main(argv, stdout=out, stderr=err)
            self.assertEqual(err.getvalue(), "", f"Unexpected stderr for {argv}: {err.getvalue()!r}")
            payload = json.loads(out.getvalue())
            return rc, payload

        def _checks_map(payload: dict[str, Any]) -> dict[str, dict[str, Any]]:
            return {c["id"]: c for c in payload["checks"]}

        def _pack_lfh_and_cdh(
            fname_b: bytes,
            payload: bytes,
            ctype: int,
            lfh_off: int,
            *,
            cdh_extra: bytes = b"",
            disk_start: int = 0,
            cdh_rel_off: int | None = None,
        ) -> tuple[bytes, bytes]:
            crc = zlib.crc32(payload) & 0xFFFFFFFF
            comp = payload if ctype == zipfile.ZIP_STORED else zlib.compress(payload)[2:-4]
            lfh = (
                struct.pack(
                    "<4sHHHHHIIIHH",
                    _ZIP_LFH_MAGIC,
                    20,
                    0,
                    ctype,
                    0,
                    0,
                    crc,
                    len(comp),
                    len(payload),
                    len(fname_b),
                    0,
                )
                + fname_b
                + comp
            )
            rel_o = lfh_off if cdh_rel_off is None else cdh_rel_off
            cdh = (
                struct.pack(
                    "<4sHHHHHHIIIHHHHHII",
                    _ZIP_CDH_MAGIC,
                    20,
                    20,
                    0,
                    ctype,
                    0,
                    0,
                    crc,
                    len(comp),
                    len(payload),
                    len(fname_b),
                    len(cdh_extra),
                    0,
                    disk_start,
                    0,
                    0,
                    rel_o,
                )
                + fname_b
                + cdh_extra
            )
            return lfh, cdh

        def _read_clean_items(apk_path: Path) -> list[tuple[bytes, bytes, int]]:
            with zipfile.ZipFile(apk_path, "r") as zf_in:
                return [
                    (i.filename.encode("utf-8"), zf_in.read(i), i.compress_type)
                    for i in zf_in.infolist()
                ]

        bad_elf_4kb = _build_synthetic_elf64(
            e_type=_ELF_ET_DYN, e_machine=_ELF_EM_AARCH64, pt_loads=(0x1000,)
        )

        # ------------------------------------------------------------------
        # 1. IT6-FIX-01: Single-EOCD concat > 0 Dual-CD Polyglot (std, Z64, debug.apk)
        # ------------------------------------------------------------------
        def _write_concat_dual_cd_polyglot(apk_path: Path, *, zip64: bool) -> None:
            clean_items = _read_clean_items(apk_path)
            evil_items: list[tuple[bytes, bytes, int]] = []
            for fn, d, ct in clean_items:
                if fn == b"AndroidManifest.xml":
                    evil_items.append((fn, b"NOT_AXML_EVIL_MANIFEST", zipfile.ZIP_DEFLATED))
                elif fn == b"classes.dex":
                    evil_items.append((fn, b"NOT_DEX_EVIL_BYTECODE", zipfile.ZIP_DEFLATED))
                elif fn == b"lib/arm64-v8a/libmahayana_app_host.so":
                    evil_items.append((fn, bad_elf_4kb, zipfile.ZIP_DEFLATED))
                elif fn == b"assets/runtime/rootfs.tar.xz":
                    evil_items.append((fn, b"DEFLATED_GARBAGE" * 8, zipfile.ZIP_DEFLATED))
                else:
                    evil_items.append((fn, d, ct))

            cd_size_est = sum(46 + len(fn) for fn, _, _ in clean_items)
            buf = bytearray()
            cd_android = bytearray()
            for fn, d, ct in evil_items:
                lfh, cdh = _pack_lfh_and_cdh(fn, d, ct, len(buf))
                buf.extend(lfh)
                cd_android.extend(cdh)
            if len(buf) < cd_size_est:
                buf.extend(b"\x00" * (cd_size_est - len(buf)))

            cd_python = bytearray()
            for fn, d, ct in clean_items:
                lfh_off = len(buf)
                lfh, cdh = _pack_lfh_and_cdh(
                    fn, d, ct, lfh_off, cdh_rel_off=lfh_off - cd_size_est
                )
                buf.extend(lfh)
                cd_python.extend(cdh)

            self.assertEqual(len(cd_android), cd_size_est)
            self.assertEqual(len(cd_python), cd_size_est)
            cd_and_off = len(buf)
            buf.extend(cd_android)
            buf.extend(cd_python)
            if zip64:
                z64_off = len(buf)
                buf.extend(
                    struct.pack(
                        "<4sQHHIIQQQQ",
                        _ZIP_Z64_EOCD_MAGIC,
                        44,
                        45,
                        45,
                        0,
                        0,
                        len(clean_items),
                        len(clean_items),
                        cd_size_est,
                        cd_and_off,
                    )
                )
                buf.extend(struct.pack("<4sIQI", _ZIP_Z64_LOCATOR_MAGIC, 0, z64_off, 1))
            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(clean_items),
                    len(clean_items),
                    cd_size_est,
                    cd_and_off,
                    0,
                )
            )
            apk_path.write_bytes(bytes(buf))

        for label, variant, use_z64 in (
            ("ATK-CONCAT-POLY-STD", "githubRelease", False),
            ("ATK-CONCAT-POLY-Z64", "githubRelease", True),
            ("ATK-CONCAT-POLY-DEBUG-APK", "debug", False),
        ):
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                target = bundle / f"Fabushi-Telegram-Mika-v2.7.0-{variant}.apk"
                _write_concat_dual_cd_polyglot(target, zip64=use_z64)
                _rewrap_bundle_hashes(bundle)
                rc, payload = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} evaded verification: {payload}")
                cmap = _checks_map(payload)
                for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                    cid = f"{pref}-{target.name}"
                    self.assertEqual(cmap[cid]["status"], "FAIL", f"{label} expected {cid}=FAIL")

        # ------------------------------------------------------------------
        # 2. IT6-FIX-01: Dual-EOCD EOCD-Comment Embedded CD Polyglot (PAD! & clen=1)
        # ------------------------------------------------------------------
        def _write_dual_eocd_comment_polyglot(apk_path: Path, *, mode: str) -> None:
            clean_items = _read_clean_items(apk_path)
            buf = bytearray()
            clean_cdhs: list[bytes] = []
            evil_cdhs: list[bytes] = []
            shared_rootfs_cdh = b""
            for fn, d, ct in clean_items:
                if fn == b"assets/runtime/rootfs.tar.xz":
                    lfh, cdh = _pack_lfh_and_cdh(fn, d, ct, len(buf))
                    buf.extend(lfh)
                    shared_rootfs_cdh = cdh
                    clean_cdhs.append(cdh)
                    evil_cdhs.append(cdh)
                else:
                    lfh_c, cdh_c = _pack_lfh_and_cdh(fn, d, ct, len(buf))
                    buf.extend(lfh_c)
                    clean_cdhs.append(cdh_c)
                    if fn == b"lib/arm64-v8a/libmahayana_app_host.so":
                        lfh_e, cdh_e = _pack_lfh_and_cdh(fn, bad_elf_4kb, ct, len(buf))
                        buf.extend(lfh_e)
                        evil_cdhs.append(cdh_e)
                    elif fn == b"AndroidManifest.xml":
                        lfh_e, cdh_e = _pack_lfh_and_cdh(fn, b"NOT_AXML_EVIL", ct, len(buf))
                        buf.extend(lfh_e)
                        evil_cdhs.append(cdh_e)
                    else:
                        evil_cdhs.append(cdh_c)
            # Append shadowed DEFLATED garbage rootfs to CD_ANDROID
            lfh_rf_e, cdh_rf_e = _pack_lfh_and_cdh(
                b"assets/runtime/rootfs.tar.xz",
                b"EVIL_DEFLATED_ROOTFS" * 8,
                zipfile.ZIP_DEFLATED,
                len(buf),
            )
            buf.extend(lfh_rf_e)
            evil_cdhs.append(cdh_rf_e)
            self.assertTrue(bool(shared_rootfs_cdh))

            cd1_off = len(buf)
            cd1_bytes = b"".join(evil_cdhs)
            buf.extend(cd1_bytes)
            eocd1_pos = len(buf)
            cd2_bytes = b"".join(clean_cdhs)
            cd2_off = eocd1_pos + 22
            if mode == "pad":
                eocd2_tail = (
                    struct.pack(
                        "<4sHHHHIIH",
                        _ZIP_EOCD_MAGIC,
                        0,
                        0,
                        len(clean_cdhs),
                        len(clean_cdhs),
                        len(cd2_bytes),
                        cd2_off,
                        0,
                    )
                    + b"PAD!"
                )
            else:
                eocd2_tail = struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(clean_cdhs),
                    len(clean_cdhs),
                    len(cd2_bytes),
                    cd2_off,
                    1,
                )
            eocd1_comment = cd2_bytes + eocd2_tail
            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(evil_cdhs),
                    len(evil_cdhs),
                    len(cd1_bytes),
                    cd1_off,
                    len(eocd1_comment),
                )
            )
            buf.extend(eocd1_comment)
            apk_path.write_bytes(bytes(buf))

        for label, variant, mode in (
            ("ATK-EOCD-POLYGLOT-PAD", "githubRelease", "pad"),
            ("ATK-EOCD-POLYGLOT-NOPAD-CLEN1", "githubRelease", "clen1"),
            ("ATK-EOCD-POLYGLOT-DEBUG-APK", "debug", "pad"),
        ):
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                target = bundle / f"Fabushi-Telegram-Mika-v2.7.0-{variant}.apk"
                _write_dual_eocd_comment_polyglot(target, mode=mode)
                _rewrap_bundle_hashes(bundle)
                rc, payload = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} evaded verification: {payload}")
                cmap = _checks_map(payload)
                for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                    cid = f"{pref}-{target.name}"
                    self.assertEqual(cmap[cid]["status"], "FAIL", f"{label} expected {cid}=FAIL")

        # ------------------------------------------------------------------
        # 3. OBS-IT6-02 (non-rootfs disk_start=1) + OBS-IT6-01 (empty 0x7075 & Overlapped UserWarning)
        # ------------------------------------------------------------------
        # 3a. CHK-CDH-DISK1-NON-ROOTFS
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "CHK-CDH-DISK1-NON-ROOTFS")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            items = _read_clean_items(primary)
            buf = bytearray()
            cdhs: list[bytes] = []
            for fn, d, ct in items:
                lfh, cdh = _pack_lfh_and_cdh(
                    fn, d, ct, len(buf), disk_start=1 if fn == b"classes.dex" else 0
                )
                buf.extend(lfh)
                cdhs.append(cdh)
            cd_off = len(buf)
            cd_bytes = b"".join(cdhs)
            buf.extend(cd_bytes)
            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(cdhs),
                    len(cdhs),
                    len(cd_bytes),
                    cd_off,
                    0,
                )
            )
            primary.write_bytes(bytes(buf))
            _rewrap_bundle_hashes(bundle)
            rc, payload = _run_cli_json(
                ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
            )
            self.assertEqual(rc, 1)
            cmap = _checks_map(payload)
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                cid = f"{pref}-{primary.name}"
                self.assertEqual(cmap[cid]["status"], "FAIL")
                self.assertIn("disk_start=1", cmap[cid]["detail"])

        # 3b. OBS-IT6-01: Empty 0x7075 (dsz=5) -> stderr="" AND all 3 checks FAIL
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "CHK-7075-EMPTY-DSZ5")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            items = _read_clean_items(primary)
            buf = bytearray()
            cdhs = []
            for fn, d, ct in items:
                empty_7075 = (
                    struct.pack("<HHBI", 0x7075, 5, 1, zlib.crc32(fn) & 0xFFFFFFFF)
                    if fn == b"classes.dex"
                    else b""
                )
                lfh, cdh = _pack_lfh_and_cdh(fn, d, ct, len(buf), cdh_extra=empty_7075)
                buf.extend(lfh)
                cdhs.append(cdh)
            cd_off = len(buf)
            cd_bytes = b"".join(cdhs)
            buf.extend(cd_bytes)
            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(cdhs),
                    len(cdhs),
                    len(cd_bytes),
                    cd_off,
                    0,
                )
            )
            primary.write_bytes(bytes(buf))
            _rewrap_bundle_hashes(bundle)
            rc, payload = _run_cli_json(
                ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
            )
            self.assertEqual(rc, 1, f"Empty 0x7075 dsz=5 evaded check: {payload}")
            cmap = _checks_map(payload)
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                self.assertEqual(cmap[f"{pref}-{primary.name}"]["status"], "FAIL")

        # 3c. OBS-IT6-01: Overlapped entries UserWarning -> stderr="" AND all 3 checks FAIL
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "ATK-OVERLAP-ENTRIES")
            primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
            items = _read_clean_items(primary)
            buf = bytearray()
            cdhs = []
            rf_off = 0
            rf_payload = b""
            for fn, d, ct in items:
                if fn == b"assets/runtime/rootfs.tar.xz":
                    rf_off = len(buf)
                    rf_payload = d
                lfh, cdh = _pack_lfh_and_cdh(fn, d, ct, len(buf))
                buf.extend(lfh)
                cdhs.append(cdh)
            # Add an extra entry pointing to the exact same LFH offset (overlap!)
            _, dup_overlap_cdh = _pack_lfh_and_cdh(
                b"assets/runtime/rootfs.tar.xz",
                rf_payload,
                zipfile.ZIP_STORED,
                rf_off,
            )
            cdhs.append(dup_overlap_cdh)
            cd_off = len(buf)
            cd_bytes = b"".join(cdhs)
            buf.extend(cd_bytes)
            buf.extend(
                struct.pack(
                    "<4sHHHHIIH",
                    _ZIP_EOCD_MAGIC,
                    0,
                    0,
                    len(cdhs),
                    len(cdhs),
                    len(cd_bytes),
                    cd_off,
                    0,
                )
            )
            primary.write_bytes(bytes(buf))
            _rewrap_bundle_hashes(bundle)
            rc, payload = _run_cli_json(
                ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
            )
            self.assertEqual(rc, 1)
            cmap = _checks_map(payload)
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                self.assertEqual(cmap[f"{pref}-{primary.name}"]["status"], "FAIL")

        # 3d. Positive zero-regression: Extensible ZIP64 EOCD (concat == 0, extra_size = 44 + 24, std & sentinel EOCD)
        for label, use_sentinel in (
            ("POS-EXTENSIBLE-Z64-CONCAT0-EXACT", False),
            ("POS-EXTENSIBLE-Z64-CONCAT0-SENTINEL", True),
        ):
            with tempfile.TemporaryDirectory() as tmp:
                bundle = _build_synthetic_release_bundle(Path(tmp) / label)
                primary = bundle / "Fabushi-Telegram-Mika-v2.7.0-githubRelease.apk"
                items = _read_clean_items(primary)
                buf = bytearray()
                cdhs = []
                for fn, d, ct in items:
                    lfh, cdh = _pack_lfh_and_cdh(fn, d, ct, len(buf))
                    buf.extend(lfh)
                    cdhs.append(cdh)
                cd_off = len(buf)
                cd_bytes = b"".join(cdhs)
                buf.extend(cd_bytes)
                z64_ext = b"EXTENSIBLE_ZIP64_PAYLOAD"
                z64_off = len(buf)
                buf.extend(
                    struct.pack(
                        "<4sQHHIIQQQQ",
                        _ZIP_Z64_EOCD_MAGIC,
                        44 + len(z64_ext),
                        45,
                        45,
                        0,
                        0,
                        len(cdhs),
                        len(cdhs),
                        len(cd_bytes),
                        cd_off,
                    )
                )
                buf.extend(z64_ext)
                buf.extend(struct.pack("<4sIQI", _ZIP_Z64_LOCATOR_MAGIC, 0, z64_off, 1))
                buf.extend(
                    struct.pack(
                        "<4sHHHHIIH",
                        _ZIP_EOCD_MAGIC,
                        0xFFFF if use_sentinel else 0,
                        0xFFFF if use_sentinel else 0,
                        0xFFFF if use_sentinel else len(cdhs),
                        0xFFFF if use_sentinel else len(cdhs),
                        0xFFFFFFFF if use_sentinel else len(cd_bytes),
                        0xFFFFFFFF if use_sentinel else cd_off,
                        0,
                    )
                )
                primary.write_bytes(bytes(buf))
                _rewrap_bundle_hashes(bundle)
                rc, payload = _run_cli_json(
                    ["--mode=apk", f"--apk-dir={bundle}", "--tag=v2.7.0", "--json"]
                )
                self.assertEqual(rc, 0, f"{label} regressed: {payload}")
                self.assertTrue(payload["passed"])

        # ------------------------------------------------------------------
        # 4. IT6-FIX-02: STATIC-MANIFEST-01 Symlink & XML-Namespace Isolation (all 6 attacks + root symlink)
        # ------------------------------------------------------------------
        manifest_attacks: list[tuple[str, Any]] = [
            (
                "ATK-MANIFEST-SYMLINK-MAIN-TO-GH",
                lambda r: (
                    (r / "mobile/android/app/src/main/AndroidManifest.xml").unlink(),
                    os.symlink(
                        "../githubRelease/AndroidManifest.xml",
                        r / "mobile/android/app/src/main/AndroidManifest.xml",
                    ),
                ),
            ),
            (
                "ATK-MANIFEST-SYMLINK-RELEASE-TO-GH",
                lambda r: (
                    (r / "mobile/android/app/src/release").mkdir(parents=True, exist_ok=True),
                    os.symlink(
                        "../githubRelease/AndroidManifest.xml",
                        r / "mobile/android/app/src/release/AndroidManifest.xml",
                    ),
                ),
            ),
            (
                "ATK-MANIFEST-SYMLINK-GH-TO-MAIN-LEAK",
                lambda r: (
                    _write_text(
                        r / "mobile/android/app/src/main/AndroidManifest.xml",
                        '<?xml version="1.0" encoding="utf-8"?>\n'
                        '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
                        '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n'
                        "</manifest>\n",
                    ),
                    (r / "mobile/android/app/src/githubRelease/AndroidManifest.xml").unlink(),
                    os.symlink(
                        "../main/AndroidManifest.xml",
                        r / "mobile/android/app/src/githubRelease/AndroidManifest.xml",
                    ),
                ),
            ),
            (
                "ATK-MANIFEST-SYMLINK-DIR-RELEASE-TO-GH",
                lambda r: os.symlink(
                    "githubRelease", r / "mobile/android/app/src/release"
                ),
            ),
            (
                "ATK-MANIFEST-SYMLINK-DIR-GH-TO-MAIN-LEAK",
                lambda r: (
                    _write_text(
                        r / "mobile/android/app/src/main/AndroidManifest.xml",
                        '<?xml version="1.0" encoding="utf-8"?>\n'
                        '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
                        '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n'
                        "</manifest>\n",
                    ),
                    (r / "mobile/android/app/src/githubRelease/AndroidManifest.xml").unlink(),
                    (r / "mobile/android/app/src/githubRelease").rmdir(),
                    os.symlink("main", r / "mobile/android/app/src/githubRelease"),
                ),
            ),
            (
                "ATK-XML-NAMESPACED-TAG-GH",
                lambda r: _write_text(
                    r / "mobile/android/app/src/githubRelease/AndroidManifest.xml",
                    '<?xml version="1.0" encoding="utf-8"?>\n'
                    '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
                    'xmlns:foo="http://evil.example">\n'
                    '    <foo:uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n'
                    "</manifest>\n",
                ),
            ),
            (
                "ATK-MANIFEST-SYMLINK-ANDROID-ROOT",
                lambda r: (
                    (r / "mobile/android").rename(r / "mobile/android_real"),
                    os.symlink("android_real", r / "mobile/android"),
                ),
            ),
        ]
        for label, mutate_fn in manifest_attacks:
            with tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                _build_synthetic_compliant_repo(root)
                mutate_fn(root)
                rc, payload = _run_cli_json(
                    ["--mode=static", f"--repo-root={root}", "--json"]
                )
                self.assertEqual(rc, 1, f"{label} bypassed STATIC-MANIFEST-01: {payload}")
                m_check = _checks_map(payload)["STATIC-MANIFEST-01"]
                self.assertEqual(m_check["status"], "FAIL", f"{label} detail: {m_check}")

        # ------------------------------------------------------------------
        # 5. IT6-FIX-03 & IT6-FIX-04: Symmetrical Elvis LHS, Multiline, Duplicates, get(), String-Shadow, .kts
        # ------------------------------------------------------------------
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            app_gradle = root / "mobile/android/app/build.gradle"
            mika_gradle = root / "mobile/android/mika-agent/build.gradle.kts"
            orig_app = app_gradle.read_text(encoding="utf-8")
            orig_mika = mika_gradle.read_text(encoding="utf-8")

            vc_orig = "versionCode = (project.findProperty('versionCode') ?: '20700').toString().toInteger()"
            vn_orig = "versionName = (project.findProperty('versionName') ?: '2.7.0').toString()"
            mika_vn_orig = (
                'val resolvedVersionName: String =\n'
                '    (project.findProperty("versionName")?.toString()?.trim()?.takeIf { it.isNotEmpty() }) ?: "2.7.0"'
            )
            mika_vc_orig = (
                'val resolvedVersionCode: Int =\n'
                '    (project.findProperty("versionCode")?.toString()?.trim()?.takeIf { it.isNotEmpty() })\n'
                '        ?.let { it.toInt() } ?: 20700'
            )

            def _rep(src: str, old: str, new: str) -> str:
                self.assertIn(old, src)
                return src.replace(old, new, 1)

            version_attacks: list[tuple[str, Path, str]] = [
                # IT6-FIX-03: Mika chained & constant-left Elvis
                (
                    "ATK-MIKA-CHAINED-ELVIS-VC",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int = (project.findProperty("versionCode")?.toString()?.toIntOrNull()) ?: 20500 ?: 20700',
                    ),
                ),
                (
                    "ATK-MIKA-CHAINED-ELVIS-VN",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = (project.findProperty("versionName")?.toString()) ?: "2.5.0" ?: "2.7.0"',
                    ),
                ),
                (
                    "ATK-MIKA-TAKEIF-CHAINED-ELVIS-VC",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int = (project.findProperty("versionCode")?.toString()?.toIntOrNull() ?: 20500).takeIf { it > 0 } ?: 20700',
                    ),
                ),
                (
                    "ATK-MIKA-TAKEIF-CHAINED-ELVIS-VN",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = (project.findProperty("versionName")?.toString() ?: "2.5.0").takeIf { it.isNotEmpty() } ?: "2.7.0"',
                    ),
                ),
                (
                    "ATK-MIKA-CONST-LEFT-ELVIS-VC",
                    mika_gradle,
                    _rep(orig_mika, mika_vc_orig, "val resolvedVersionCode: Int = 20500 ?: 20700"),
                ),
                (
                    "ATK-MIKA-CONST-LEFT-ELVIS-VN",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = "2.5.0" ?: "2.7.0"',
                    ),
                ),
                (
                    "ATK-MIKA-UNSAFE-DOT-LET-ELVIS-VC",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int = project.findProperty("versionCode").let { 20500 } ?: 20700',
                    ),
                ),
                # IT6-FIX-03: App chained & constant-left Elvis
                (
                    "ATK-APP-PAREN-CHAINED-ELVIS-VC-STR",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (project.findProperty('versionCode') ?: ('20500') ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-APP-PAREN-CHAINED-ELVIS-VC-INT",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (project.findProperty('versionCode') ?: (20500) ?: 20700)",
                    ),
                ),
                (
                    "ATK-APP-EXPR-CHAINED-ELVIS-VC",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (project.findProperty('versionCode') ?: Integer.valueOf(20500) ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-APP-PAREN-CHAINED-ELVIS-VN",
                    app_gradle,
                    _rep(
                        orig_app,
                        vn_orig,
                        "versionName = (project.findProperty('versionName') ?: ('2.5.0') ?: '2.7.0').toString()",
                    ),
                ),
                (
                    "ATK-APP-CONST-LEFT-ELVIS-VC-INT",
                    app_gradle,
                    _rep(orig_app, vc_orig, "versionCode = (20500 ?: 20700)"),
                ),
                (
                    "ATK-APP-CONST-LEFT-ELVIS-VC-STR",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = ('20500' ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-APP-CONST-LEFT-ELVIS-VN",
                    app_gradle,
                    _rep(orig_app, vn_orig, "versionName = ('2.5.0' ?: '2.7.0').toString()"),
                ),
                (
                    "ATK-APP-NESTED-PAREN-ELVIS-VC",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = ((project.findProperty('versionCode') ?: '20500') ?: '20700').toString().toInteger()",
                    ),
                ),
                # IT6-FIX-04: Multiline, duplicates, string-shadow, custom get(), single-quoted .kts
                (
                    "ATK-APP-MULTILINE-CHAIN-MINUS",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (project.findProperty('versionCode') ?: '20700')\n            .toString().toInteger() - 100",
                    ),
                ),
                (
                    "ATK-APP-MULTILINE-PAREN-CHAIN-MINUS",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (\n            project.findProperty('versionCode') ?: '20700'\n        )\n            .toString().toInteger() - 100",
                    ),
                ),
                (
                    "ATK-APP-MULTILINE-DIRECT-MINUS",
                    app_gradle,
                    _rep(orig_app, vc_orig, "versionCode = 20700\n            .minus(100)"),
                ),
                (
                    "ATK-APP-MULTILINE-VN-CONCAT",
                    app_gradle,
                    _rep(
                        orig_app,
                        vn_orig,
                        "versionName = (project.findProperty('versionName') ?: '2.7.0')\n            .toString() + '-dirty'",
                    ),
                ),
                (
                    "ATK-APP-DUPLICATE-OVERRIDE-VC",
                    app_gradle,
                    _rep(orig_app, vc_orig, "versionCode = 20700\n        versionCode = 20500"),
                ),
                (
                    "ATK-APP-DUPLICATE-OVERRIDE-VN",
                    app_gradle,
                    _rep(orig_app, vn_orig, "versionName = '2.7.0'\n        versionName = '2.5.0'"),
                ),
                (
                    "ATK-APP-DUPLICATE-DEFAULTCONFIG",
                    app_gradle,
                    orig_app.replace(
                        "    androidResources {",
                        "    defaultConfig {\n        versionCode = 20500\n        versionName = '2.5.0'\n    }\n    androidResources {",
                        1,
                    ),
                ),
                (
                    "ATK-APP-STRING-SHADOW-VC",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        'def note = """\n        versionCode = 20700\n        """\n        versionCode = 20500',
                    ),
                ),
                (
                    "ATK-APP-TRIPLE-SINGLE-STRING-SHADOW",
                    app_gradle,
                    _rep(
                        _rep(
                            orig_app,
                            vc_orig,
                            "def s = '''\n        // fake comment\n        /* not a real comment\n        versionCode = 20700\n        versionName = '2.7.0'\n        '''\n        versionCode = 20500",
                        ),
                        vn_orig,
                        "versionName = '2.5.0'",
                    ),
                ),
                (
                    "ATK-MIKA-RAW-STRING-SHADOW",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val doc = """\nval resolvedVersionCode: Int = 20700\n"""\nval resolvedVersionCode: Int = 20500',
                    ),
                ),
                (
                    "ATK-MIKA-CUSTOM-GETTER-VC",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        "val resolvedVersionCode: Int = 20700\n    get() = 20500",
                    ),
                ),
                (
                    "ATK-MIKA-CUSTOM-GETTER-VN",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = "2.7.0"\n    get() = "2.5.0"',
                    ),
                ),
                (
                    "ATK-MIKA-SINGLE-QUOTED-STR",
                    mika_gradle,
                    _rep(orig_mika, mika_vn_orig, "val resolvedVersionName: String = '2.7.0'"),
                ),
                (
                    "ATK-MIKA-DUPLICATE-VC",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        "val resolvedVersionCode: Int = 20700\nval resolvedVersionCode: Int = 20500",
                    ),
                ),
                (
                    "ATK-MIKA-MUTABLE-VAR-VC",
                    mika_gradle,
                    _rep(orig_mika, mika_vc_orig, "var resolvedVersionCode: Int = 20700"),
                ),
                (
                    "ATK-MIKA-MULTILINE-MINUS",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        "val resolvedVersionCode: Int = 20700\n    .minus(100)",
                    ),
                ),
            ]
            for label, target_file, mutated_text in version_attacks:
                try:
                    target_file.write_text(mutated_text, encoding="utf-8")
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 1, f"{label} bypassed STATIC-VERSION-01: {payload}")
                    self.assertEqual(
                        _checks_map(payload)["STATIC-VERSION-01"]["status"],
                        "FAIL",
                        f"{label} should fail STATIC-VERSION-01",
                    )
                finally:
                    app_gradle.write_text(orig_app, encoding="utf-8")
                    mika_gradle.write_text(orig_mika, encoding="utf-8")

            # Positive IT6-FIX-03 & IT6-FIX-04 checks
            positive_version_cases: list[tuple[str, str, str]] = [
                (
                    "POS-CHAINED-DYNAMIC-LOOKUP",
                    _rep(
                        _rep(
                            orig_app,
                            vc_orig,
                            "versionCode = (project.findProperty('versionCode') ?: System.getenv('VC') ?: '20700').toString().toInteger()",
                        ),
                        vn_orig,
                        "versionName = (project.findProperty('versionName') ?: providers.gradleProperty('vn').orNull ?: '2.7.0').toString()",
                    ),
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int =\n'
                        '    project.findProperty("versionCode")?.toString()?.toIntOrNull()\n'
                        '        ?: System.getenv("VC")?.toIntOrNull()\n'
                        '        ?: 20700',
                    ),
                ),
                (
                    "POS-APP-MULTILINE-CHAIN-VALID",
                    _rep(
                        _rep(
                            orig_app,
                            vc_orig,
                            "versionCode = (project.findProperty('versionCode') ?: '20700')\n            .toString().toInteger()",
                        ),
                        vn_orig,
                        "versionName = (project.findProperty('versionName') ?: '2.7.0')\n            .toString()",
                    ),
                    orig_mika,
                ),
                (
                    "POS-GROOVY-SPACE-DIRECT-AND-BENIGN-TRIPLE-SINGLE",
                    _rep(
                        _rep(
                            orig_app,
                            vc_orig,
                            "def doc = '''/* benign comment-like text */'''\n        versionCode 20700",
                        ),
                        vn_orig,
                        "versionName '2.7.0'",
                    ),
                    orig_mika,
                ),
                (
                    "POS-CRLF-GRADLE",
                    orig_app.replace("\n", "\r\n"),
                    orig_mika.replace("\n", "\r\n"),
                ),
            ]
            for label, app_v, mika_v in positive_version_cases:
                try:
                    app_gradle.write_bytes(app_v.encode("utf-8"))
                    mika_gradle.write_bytes(mika_v.encode("utf-8"))
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 0, f"{label} regressed: {payload}")
                    self.assertEqual(_checks_map(payload)["STATIC-VERSION-01"]["status"], "PASS")
                finally:
                    app_gradle.write_text(orig_app, encoding="utf-8")
                    mika_gradle.write_text(orig_mika, encoding="utf-8")

    def test_it8_rev_it7_elvis_allowlist_dollar_slashy_and_dot_override(self) -> None:
        def _run_cli_json(argv: list[str]) -> tuple[int, dict[str, Any]]:
            out = io.StringIO()
            err = io.StringIO()
            rc = main(argv, stdout=out, stderr=err)
            self.assertEqual(err.getvalue(), "", f"Unexpected stderr for {argv}: {err.getvalue()!r}")
            payload = json.loads(out.getvalue())
            return rc, payload

        def _checks_map(payload: dict[str, Any]) -> dict[str, dict[str, Any]]:
            return {c["id"]: c for c in payload["checks"]}

        # 1. Direct lexer length & newline invariants for Groovy dollar-slashy $/ ... /$
        groovy_samples = [
            "def x = $/\n versionCode = 20700\n /*\n /$\n versionCode = 20500\n // */\n",
            "def y = $/ $$ $/ ${ /* inner comment */ 1 + 2 } $${not_interp} /$\n",
            "def esc_close = $/ versionCode = 20700 $//$ versionCode = 20500\n",
            "def nested = $/ outer ${ def inner = $/ /* keep */ /$; inner } tail /$\n",
            "def edge = $/ ends with dollar $",
            "def div = price$/2 // real comment\n",
        ]
        for sample in groovy_samples:
            stripped = _strip_groovy_comments(sample)
            masked = _mask_groovy_strings(stripped)
            self.assertEqual(len(stripped), len(sample))
            self.assertEqual(len(masked), len(sample))
            src_nls = [idx for idx, ch in enumerate(sample) if ch == "\n"]
            self.assertEqual([idx for idx, ch in enumerate(stripped) if ch == "\n"], src_nls)
            self.assertEqual([idx for idx, ch in enumerate(masked) if ch == "\n"], src_nls)

        ds_probe = _strip_groovy_comments(groovy_samples[0])
        self.assertIn("versionCode = 20500", ds_probe)
        ds_masked = _mask_groovy_strings(ds_probe)
        self.assertNotIn("20700", ds_masked)
        self.assertIn("versionCode = 20500", ds_masked)
        y_stripped = _strip_groovy_comments(groovy_samples[1])
        y_masked = _mask_groovy_strings(y_stripped)
        self.assertNotIn("inner comment", y_stripped)
        self.assertIn("1 + 2", y_masked)
        self.assertNotIn("not_interp", y_masked)
        esc_masked = _mask_groovy_strings(_strip_groovy_comments(groovy_samples[2]))
        self.assertNotIn("20700", esc_masked)
        self.assertIn("versionCode = 20500", esc_masked)

        # 2. End-to-end STATIC-VERSION-01 negative & positive regressions for REV-IT7-01 & REV-IT7-02
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            _build_synthetic_compliant_repo(root)
            app_gradle = root / "mobile/android/app/build.gradle"
            mika_gradle = root / "mobile/android/mika-agent/build.gradle.kts"
            orig_app = app_gradle.read_text(encoding="utf-8")
            orig_mika = mika_gradle.read_text(encoding="utf-8")

            vc_orig = "versionCode = (project.findProperty('versionCode') ?: '20700').toString().toInteger()"
            vn_orig = "versionName = (project.findProperty('versionName') ?: '2.7.0').toString()"
            mika_vn_orig = (
                'val resolvedVersionName: String =\n'
                '    (project.findProperty("versionName")?.toString()?.trim()?.takeIf { it.isNotEmpty() }) ?: "2.7.0"'
            )
            mika_vc_orig = (
                'val resolvedVersionCode: Int =\n'
                '    (project.findProperty("versionCode")?.toString()?.trim()?.takeIf { it.isNotEmpty() })\n'
                '        ?.let { it.toInt() } ?: 20700'
            )

            def _rep(src: str, old: str, new: str) -> str:
                self.assertIn(old, src)
                return src.replace(old, new, 1)

            rev_it7_attacks: list[tuple[str, Path, str]] = [
                # REV-IT7-01: All 8 Reviewer 1 bypasses + provider/2-arg hardening
                (
                    "ATK-REV-IT7-01-APP-PROVIDER-ORELSE",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (providers.gradleProperty('versionCode').orElse('20500').orNull ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-MIKA-PROVIDER-ORELSE",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = providers.gradleProperty("versionName").orElse("2.5.0").orNull ?: "2.7.0"',
                    ),
                ),
                (
                    "ATK-REV-IT7-01-APP-PROVIDER-GETORELSE",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (providers.gradleProperty('versionCode').getOrElse('20500') ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-APP-GROOVY-WITH",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (project.findProperty('versionCode').with { 20500 } ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-APP-GROOVY-INSPECT",
                    app_gradle,
                    _rep(
                        orig_app,
                        vn_orig,
                        "versionName = (project.findProperty('versionName').inspect() ?: '2.7.0').toString()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-MIKA-OREMPTY",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = project.findProperty("versionName")?.toString().orEmpty() ?: "2.7.0"',
                    ),
                ),
                (
                    "ATK-REV-IT7-01-MIKA-OREMPTY-LENGTH",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int = project.findProperty("versionCode")?.toString().orEmpty().length ?: 20700',
                    ),
                ),
                (
                    "ATK-REV-IT7-01-MIKA-HASHCODE",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int = project.findProperty("versionCode").hashCode() ?: 20700',
                    ),
                ),
                (
                    "ATK-REV-IT7-01-MIKA-PAREN-OREMPTY",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = (project.findProperty("versionName")?.toString()).orEmpty() ?: "2.7.0"',
                    ),
                ),
                (
                    "ATK-REV-IT7-01-APP-PROVIDER-SAFE-ORELSE",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (providers.gradleProperty('versionCode')?.orElse('20500')?.orNull ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-APP-PROVIDER-NO-UNWRAP",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (providers.gradleProperty('versionCode') ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-APP-PROVIDER-MAP",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (providers.gradleProperty('versionCode').map { '20500' }.orNull ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-APP-SYS-GETPROP-2ARG",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "versionCode = (System.getProperty('versionCode', '20500') ?: '20700').toString().toInteger()",
                    ),
                ),
                (
                    "ATK-REV-IT7-01-MIKA-ORNULL-CALL",
                    mika_gradle,
                    _rep(
                        orig_mika,
                        mika_vn_orig,
                        'val resolvedVersionName: String = providers.gradleProperty("versionName").orNull() ?: "2.7.0"',
                    ),
                ),
                # REV-IT7-02: Dollar-slashy comment confusion & outside-block defaultConfig dot-overrides
                (
                    "ATK-REV-IT7-02-DOLLAR-SLASHY-COMMENT-CONFUSION",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "def x = $/\n        versionCode = 20700\n        /*\n        /$\n        versionCode = 20500\n        // */",
                    ),
                ),
                (
                    "ATK-REV-IT7-02-DOLLAR-SLASHY-ESCAPED-CLOSE",
                    app_gradle,
                    _rep(
                        orig_app,
                        vc_orig,
                        "def x = $/ versionCode = 20700 $//$\n        versionCode = 20500",
                    ),
                ),
                (
                    "ATK-REV-IT7-02-OUTSIDE-DC-DOT-VC",
                    app_gradle,
                    _rep(
                        orig_app,
                        "    androidResources {",
                        "    defaultConfig.versionCode = 20500\n    androidResources {",
                    ),
                ),
                (
                    "ATK-REV-IT7-02-OUTSIDE-ANDROID-DC-DOT-VN",
                    app_gradle,
                    orig_app + "\nandroid.defaultConfig.versionName = '2.5.0'\n",
                ),
                (
                    "ATK-REV-IT7-02-OUTSIDE-DC-SETTER-VC",
                    app_gradle,
                    _rep(
                        orig_app,
                        "    androidResources {",
                        "    defaultConfig.setVersionCode(20500)\n    androidResources {",
                    ),
                ),
                (
                    "ATK-REV-IT7-02-OUTSIDE-DC-COMPOUND-VC",
                    app_gradle,
                    _rep(
                        orig_app,
                        "    androidResources {",
                        "    defaultConfig.versionCode -= 100\n    androidResources {",
                    ),
                ),
                (
                    "ATK-REV-IT7-02-OUTSIDE-DC-SPACE-SETTER",
                    app_gradle,
                    _rep(
                        orig_app,
                        "    androidResources {",
                        "    defaultConfig.versionCode 20500\n    androidResources {",
                    ),
                ),
                (
                    "ATK-REV-IT7-02-OUTSIDE-DC-WITH-BLOCK",
                    app_gradle,
                    orig_app + "\nandroid.defaultConfig.with { versionCode = 20500 }\n",
                ),
            ]
            for label, target_file, mutated_text in rev_it7_attacks:
                try:
                    target_file.write_text(mutated_text, encoding="utf-8")
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 1, f"{label} bypassed STATIC-VERSION-01: {payload}")
                    self.assertEqual(
                        _checks_map(payload)["STATIC-VERSION-01"]["status"],
                        "FAIL",
                        f"{label} should fail STATIC-VERSION-01",
                    )
                finally:
                    app_gradle.write_text(orig_app, encoding="utf-8")
                    mika_gradle.write_text(orig_mika, encoding="utf-8")

            # Positive zero-regression cases for REV-IT7-01 & REV-IT7-02
            rev_it7_positives: list[tuple[str, str, str]] = [
                (
                    "POS-REV-IT7-01-PROVIDER-ORNULL-AND-GETORNULL",
                    _rep(
                        _rep(
                            orig_app,
                            vc_orig,
                            "versionCode = (providers.gradleProperty('versionCode').orNull ?: '20700').toString().toInteger()",
                        ),
                        vn_orig,
                        "versionName = (providers.gradleProperty('versionName').getOrNull() ?: '2.7.0').toString()",
                    ),
                    _rep(
                        _rep(
                            orig_mika,
                            mika_vc_orig,
                            'val resolvedVersionCode: Int =\n'
                            '    providers.gradleProperty("versionCode").orNull?.toIntOrNull() ?: 20700',
                        ),
                        mika_vn_orig,
                        'val resolvedVersionName: String =\n'
                        '    providers.gradleProperty("versionName").getOrNull() ?: "2.7.0"',
                    ),
                ),
                (
                    "POS-REV-IT7-01-PAREN-SAFE-CHAIN-AND-PROPS",
                    _rep(
                        _rep(
                            orig_app,
                            vc_orig,
                            "versionCode = (project.properties['versionCode']?.toString() ?: '20700').toInteger()",
                        ),
                        vn_orig,
                        "versionName = ((project.findProperty('versionName')?.toString()) ?: '2.7.0').toString()",
                    ),
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int =\n'
                        '    (project.findProperty("versionCode")?.toString()?.toIntOrNull()) ?: 20700',
                    ),
                ),
                (
                    "POS-REV-IT7-01-LIVE-MIKA-LAMBDA-THROW-AND-PROVIDER",
                    orig_app,
                    _rep(
                        orig_mika,
                        mika_vc_orig,
                        'val resolvedVersionCode: Int =\n'
                        '    (providers.gradleProperty("versionCode").orNull?.trim()?.takeIf { it.isNotEmpty() })\n'
                        '        ?.let { raw ->\n'
                        '            raw.toIntOrNull()?.takeIf { it > 0 }\n'
                        '                ?: throw GradleException("Invalid versionCode")\n'
                        '        } ?: 20700',
                    ),
                ),
                (
                    "POS-REV-IT7-02-BENIGN-DOLLAR-SLASHY-AND-READS",
                    _rep(
                        orig_app,
                        "    androidResources {",
                        "    def doc = $/\n        $$ $/ ${ /* comment */ 'ok' } /* not-comment */\n    /$\n"
                        "    println defaultConfig.versionCode\n"
                        "    println defaultConfig.versionCode   // trailing comment\n"
                        "    if (defaultConfig.versionCode > 0 && defaultConfig.versionCode == 20700) {\n"
                        "        def label = defaultConfig.versionName + '!'\n"
                        "        def asStr = defaultConfig.versionCode as String\n"
                        "    }\n"
                        "    androidResources {",
                    ),
                    orig_mika,
                ),
            ]
            for label, app_v, mika_v in rev_it7_positives:
                try:
                    app_gradle.write_text(app_v, encoding="utf-8")
                    mika_gradle.write_text(mika_v, encoding="utf-8")
                    rc, payload = _run_cli_json(
                        ["--mode=static", f"--repo-root={root}", "--json"]
                    )
                    self.assertEqual(rc, 0, f"{label} regressed: {payload}")
                    cmap = _checks_map(payload)
                    self.assertEqual(cmap["STATIC-VERSION-01"]["status"], "PASS")
                    self.assertEqual(cmap["STATIC-PACKAGING-FLAGS-01"]["status"], "PASS")
                finally:
                    app_gradle.write_text(orig_app, encoding="utf-8")
                    mika_gradle.write_text(orig_mika, encoding="utf-8")

    def test_v270_python3123_overlap_spans_and_distinct_filenames(self) -> None:
        """Verify overlapping/shared LFH offsets fail closed on Python 3.12.3+ even with distinct filenames."""
        def _run_cli_json(argv: list[str]) -> tuple[int, dict[str, Any]]:
            stdout = io.StringIO()
            stderr = io.StringIO()
            rc = main(argv, stdout=stdout, stderr=stderr)
            self.assertEqual(stderr.getvalue(), "", f"Unexpected stderr for {argv}: {stderr.getvalue()!r}")
            return rc, json.loads(stdout.getvalue())

        def _checks_map(payload: dict[str, Any]) -> dict[str, dict[str, Any]]:
            return {c["id"]: c for c in payload["checks"]}

        def _rewrap_bundle_hashes(bundle_dir: Path) -> None:
            man_path = bundle_dir / "fabushi-android-update.json"
            man = json.loads(man_path.read_text(encoding="utf-8"))
            primary_path = bundle_dir / man["apk"]
            man["sha256"] = sha256_file(primary_path)
            man["size"] = primary_path.stat().st_size
            man_path.write_text(json.dumps(man, indent=2) + "\n", encoding="utf-8")
            apks = sorted(p for p in bundle_dir.iterdir() if p.suffix == ".apk")
            lines = [f"{sha256_file(p)}  {p.name}" for p in apks]
            lines.append(f"{sha256_file(man_path)}  {man_path.name}")
            (bundle_dir / "SHA256SUMS").write_text("\n".join(lines) + "\n", encoding="utf-8")

        def _pack_pair(fn: bytes, data: bytes, ctype: int, rel_off: int) -> tuple[bytes, bytes]:
            crc = zlib.crc32(data) & 0xFFFFFFFF
            comp = data if ctype == zipfile.ZIP_STORED else zlib.compress(data)[2:-4]
            lfh = (
                struct.pack(
                    "<4sHHHHHIIIHH",
                    _ZIP_LFH_MAGIC, 20, 0, ctype, 0, 0, crc, len(comp), len(data), len(fn), 0
                )
                + fn
                + comp
            )
            cdh = (
                struct.pack(
                    "<4sHHHHHHIIIHHHHHII",
                    _ZIP_CDH_MAGIC, 20, 20, 0, ctype, 0, 0, crc, len(comp), len(data), len(fn), 0, 0, 0, 0, 0, rel_off
                )
                + fn
            )
            return lfh, cdh

        # Case 1: Two distinct filenames pointing to identical LFH offset
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "ATK-SHARED-LFH-DISTINCT-NAME")
            primary = bundle / f"Fabushi-Telegram-Mika-v{TARGET_VERSION_NAME}-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf:
                items = [(i.filename.encode("utf-8"), zf.read(i), i.compress_type) for i in zf.infolist()]
            buf = bytearray()
            cdhs: list[bytes] = []
            dex_off = 0
            dex_data = b""
            for fn, data, ct in items:
                if fn == b"classes.dex":
                    dex_off = len(buf)
                    dex_data = data
                lfh, cdh = _pack_pair(fn, data, ct, len(buf))
                buf.extend(lfh)
                cdhs.append(cdh)
            _, alias_cdh = _pack_pair(b"assets/aliased_overlap.bin", dex_data, zipfile.ZIP_DEFLATED, dex_off)
            cdhs.append(alias_cdh)
            cd_off = len(buf)
            cd_bytes = b"".join(cdhs)
            buf.extend(cd_bytes)
            buf.extend(struct.pack("<4sHHHHIIH", _ZIP_EOCD_MAGIC, 0, 0, len(cdhs), len(cdhs), len(cd_bytes), cd_off, 0))
            primary.write_bytes(bytes(buf))
            _rewrap_bundle_hashes(bundle)
            rc, payload = _run_cli_json(["--mode=apk", f"--apk-dir={bundle}", f"--tag=v{TARGET_VERSION_NAME}", "--json"])
            self.assertEqual(rc, 1)
            cmap = _checks_map(payload)
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                cid = f"{pref}-{primary.name}"
                self.assertEqual(cmap[cid]["status"], "FAIL")
                self.assertIn("overlapping ZIP entries", cmap[cid]["detail"])

        # Case 2: Partial byte-span overlap where entry B's valid LFH sits inside entry A's stored payload
        with tempfile.TemporaryDirectory() as tmp:
            bundle = _build_synthetic_release_bundle(Path(tmp) / "ATK-PARTIAL-SPAN-OVERLAP")
            primary = bundle / f"Fabushi-Telegram-Mika-v{TARGET_VERSION_NAME}-githubRelease.apk"
            with zipfile.ZipFile(primary, "r") as zf:
                items = [(i.filename.encode("utf-8"), zf.read(i), i.compress_type) for i in zf.infolist()]
            inner_lfh, _ = _pack_pair(b"assets/smuggled.txt", b"payload", zipfile.ZIP_STORED, 0)
            outer_payload = b"PAD!" + inner_lfh + b"TAIL"
            buf = bytearray()
            cdhs = []
            for fn, data, ct in items:
                lfh, cdh = _pack_pair(fn, data, ct, len(buf))
                buf.extend(lfh)
                cdhs.append(cdh)
            outer_off = len(buf)
            outer_lfh, outer_cdh = _pack_pair(b"assets/outer.bin", outer_payload, zipfile.ZIP_STORED, outer_off)
            buf.extend(outer_lfh)
            cdhs.append(outer_cdh)
            inner_off = outer_off + 30 + len(b"assets/outer.bin") + 4
            _, inner_cdh = _pack_pair(b"assets/smuggled.txt", b"payload", zipfile.ZIP_STORED, inner_off)
            cdhs.append(inner_cdh)
            cd_off = len(buf)
            cd_bytes = b"".join(cdhs)
            buf.extend(cd_bytes)
            buf.extend(struct.pack("<4sHHHHIIH", _ZIP_EOCD_MAGIC, 0, 0, len(cdhs), len(cdhs), len(cd_bytes), cd_off, 0))
            primary.write_bytes(bytes(buf))
            _rewrap_bundle_hashes(bundle)
            rc, payload = _run_cli_json(["--mode=apk", f"--apk-dir={bundle}", f"--tag=v{TARGET_VERSION_NAME}", "--json"])
            self.assertEqual(rc, 1)
            cmap = _checks_map(payload)
            for pref in ("APK-ARCHIVE", "APK-ELF16K", "APK-ROOTFS"):
                cid = f"{pref}-{primary.name}"
                self.assertEqual(cmap[cid]["status"], "FAIL")
                self.assertIn("overlapping ZIP entries", cmap[cid]["detail"])


def run_self_test(*, verbose: bool = False, stream: Any = None) -> int:
    loader = unittest.TestLoader()
    suite = loader.loadTestsFromTestCase(_SelfTestSuite)
    runner = unittest.TextTestRunner(
        stream=stream if stream is not None else sys.stdout,
        verbosity=2 if verbose else 1,
    )
    res = runner.run(suite)
    return 0 if res.wasSuccessful() else 1


# ---------------------------------------------------------------------------
# CLI Entrypoint
# ---------------------------------------------------------------------------


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="verify_v260_opaque_e2e.py",
        description="Opaque-box static contract and binary APK verifier for Fabushi Android v2.7.0.",
    )
    parser.add_argument(
        "--mode",
        choices=("static", "apk"),
        default=None,
        help="Verification mode: 'static' (repository contracts) or 'apk' (binary release bundle).",
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="Run embedded positive + negative unit tests in temporary directories.",
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=None,
        help="Repository root for --mode=static (defaults to script parent directory).",
    )
    parser.add_argument(
        "--apk-dir",
        type=Path,
        default=None,
        help="Directory containing packaged APKs, fabushi-android-update.json, and SHA256SUMS.",
    )
    parser.add_argument("--tag", type=str, default=None, help="Expected release tag (e.g. v2.7.0).")
    parser.add_argument("--version", type=str, default=None, help="Expected versionName (e.g. 2.7.0).")
    parser.add_argument("--version-code", type=str, default=None, help="Expected versionCode (e.g. 20700).")
    parser.add_argument(
        "--expected-repo",
        type=str,
        default=CANONICAL_REPOSITORY,
        help=f"Expected GitHub OWNER/REPO (default: {CANONICAL_REPOSITORY}).",
    )
    parser.add_argument(
        "--allow-partial-variants",
        action="store_true",
        help="In --mode=apk, require primary githubRelease APK without requiring release & debug.",
    )
    parser.add_argument("--json", action="store_true", help="Emit machine-parseable JSON output.")
    parser.add_argument("--verbose", action="store_true", help="Verbose output for --self-test.")
    return parser


def _emit_report(
    *,
    mode: str,
    target: Path,
    results: list[CheckResult],
    as_json: bool,
    stdout: Any,
) -> int:
    passed_count = sum(1 for r in results if r.passed)
    failed_count = len(results) - passed_count
    all_passed = failed_count == 0 and len(results) > 0

    if as_json:
        payload = {
            "mode": mode,
            "passed": all_passed,
            "target": str(target),
            "summary": {
                "total": len(results),
                "passed": passed_count,
                "failed": failed_count,
            },
            "checks": [r.to_dict() for r in results],
        }
        stdout.write(json.dumps(payload, indent=2) + "\n")
    else:
        for r in results:
            tag = "PASS" if r.passed else "FAIL"
            stdout.write(f"[{tag}] {r.check_id}: {r.detail}\n")
        stdout.write(
            f"\nSummary ({mode}): {passed_count}/{len(results)} passed, {failed_count} failed "
            f"[{'OK' if all_passed else 'FAIL'}]\n"
        )
    return 0 if all_passed else 1


def main(
    argv: list[str] | None = None,
    *,
    stdout: Any = None,
    stderr: Any = None,
) -> int:
    out_stream = stdout if stdout is not None else sys.stdout
    err_stream = stderr if stderr is not None else sys.stderr
    parser = _build_parser()

    try:
        args = parser.parse_args(argv)
    except SystemExit as exc:
        code = exc.code if isinstance(exc.code, int) else 2
        return 0 if code == 0 else 2

    if args.self_test and args.mode is not None:
        err_stream.write("ERROR: --self-test and --mode are mutually exclusive.\n")
        return 2
    if not args.self_test and args.mode is None:
        err_stream.write("ERROR: specify either --self-test or --mode=static|apk.\n")
        return 2

    if args.self_test:
        return run_self_test(verbose=args.verbose, stream=out_stream)

    if args.mode == "static":
        try:
            repo_root = (
                args.repo_root.expanduser().resolve()
                if args.repo_root is not None
                else Path(__file__).resolve().parents[1]
            )
            is_repo_dir = repo_root.is_dir()
        except (OSError, RuntimeError) as exc:
            err_stream.write(f"ERROR: cannot resolve --repo-root: {exc}\n")
            return 2
        if not is_repo_dir:
            err_stream.write(f"ERROR: --repo-root does not exist or is not a directory: {repo_root}\n")
            return 2
        results = run_static_checks(repo_root)
        return _emit_report(
            mode="static",
            target=repo_root,
            results=results,
            as_json=args.json,
            stdout=out_stream,
        )

    # --mode=apk
    if args.apk_dir is None:
        err_stream.write("ERROR: --mode=apk requires --apk-dir=<path>.\n")
        return 2
    try:
        apk_dir = args.apk_dir.expanduser().resolve()
        is_apk_dir = apk_dir.is_dir()
    except (OSError, RuntimeError) as exc:
        err_stream.write(f"ERROR: cannot resolve --apk-dir: {exc}\n")
        return 2
    if not is_apk_dir:
        err_stream.write(f"ERROR: --apk-dir does not exist or is not a directory: {apk_dir}\n")
        return 2

    try:
        validate_repository_slug(args.expected_repo)
        if args.tag is not None:
            validate_tag_or_version_chars(args.tag, "--tag")
        if args.version is not None:
            validate_tag_or_version_chars(args.version, "--version")
        parsed_vc = (
            parse_strict_positive_int(args.version_code, "--version-code")
            if args.version_code is not None
            else None
        )
    except ValueError as exc:
        err_stream.write(f"ERROR: {exc}\n")
        return 2

    results = run_apk_checks(
        apk_dir,
        expected_tag=args.tag,
        expected_version=args.version,
        expected_version_code=parsed_vc,
        expected_repo=args.expected_repo,
        allow_partial_variants=args.allow_partial_variants,
    )
    return _emit_report(
        mode="apk",
        target=apk_dir,
        results=results,
        as_json=args.json,
        stdout=out_stream,
    )


if __name__ == "__main__":
    raise SystemExit(main())
